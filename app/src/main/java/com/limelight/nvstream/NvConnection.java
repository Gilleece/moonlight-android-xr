package com.limelight.nvstream;

import com.limelight.wired.StreamRoute;
import android.app.ActivityManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.IpPrefix;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.net.RouteInfo;
import android.os.Build;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Timer;
import java.util.TimerTask;
import java.util.concurrent.Semaphore;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

import org.xmlpull.v1.XmlPullParserException;

import com.limelight.LimeLog;
import com.limelight.nvstream.av.audio.AudioRenderer;
import com.limelight.nvstream.av.video.VideoDecoderRenderer;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.HostHttpResponseException;
import com.limelight.nvstream.http.LimelightCryptoProvider;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.calibration.StreamSample;
import com.limelight.nvstream.input.MouseButtonPacket;
import com.limelight.nvstream.jni.MoonBridge;

public class NvConnection {
    // Context parameters
    private LimelightCryptoProvider cryptoProvider;
    private String uniqueId;
    private ConnectionContext context;
    private static final Semaphore connectionAllowed = new Semaphore(1);
    private volatile boolean stopped;
    private boolean ownsBridge;
    private boolean inputEnabled;
    private int heldMouseButtons;
    private volatile Thread startup;
    private String resumeUuid, idleUuid;
    private boolean automaticResume;
    private int bitrate;
    private volatile NvHTTP resumeHttp;
    private volatile boolean resumeRefused, unreachable;
    private boolean probing;
    private StreamSample diagnostics;

    // Called before start, with a fresh meter for each transport.
    public void measureInto(StreamSample sample) {
        diagnostics = sample;
    }

    // Same lock as cancelStart and the bridge ownership transition. Never
    // poll a successor's native counters from a delayed sample.
    public synchronized StreamSample.Window sample(long now) {
        if (stopped || !ownsBridge || diagnostics == null) return null;
        return diagnostics.take(now, MoonBridge.getEstimatedRttInfo(), MoonBridge.getVideoPackets());
    }

    private final boolean isMonkey;
    private final Context appContext;

    public NvConnection(Context appContext, ComputerDetails.AddressTuple host, int httpsPort, String uniqueId, StreamConfiguration config, LimelightCryptoProvider cryptoProvider, X509Certificate serverCert)
    {
        this.appContext = appContext;
        this.cryptoProvider = cryptoProvider;
        this.uniqueId = uniqueId;

        this.context = new ConnectionContext();
        this.context.serverAddress = host;
        this.context.httpsPort = httpsPort;
        this.context.streamConfig = config;
        this.bitrate = config.getBitrate();
        this.context.serverCert = serverCert;

        // This is unique per connection
        this.context.riKey = generateRiAesKey();
        this.context.riKeyId = generateRiKeyId();

        this.isMonkey = ActivityManager.isUserAMonkey();
    }
    
    private static SecretKey generateRiAesKey() {
        try {
            KeyGenerator keyGen = KeyGenerator.getInstance("AES");

            // RI keys are 128 bits
            keyGen.init(128);

            return keyGen.generateKey();
        } catch (NoSuchAlgorithmException e) {
            e.printStackTrace();
            throw new RuntimeException(e);
        }
    }
    
    private static int generateRiKeyId() {
        return new SecureRandom().nextInt();
    }

    // A launcher tile is permission to start one advertised app on an idle PC.
    // A stale poll must never reach the Android quit-and-launch path.
    public void requireIdle(String uuid) {
        if (resumeUuid != null || uuid == null || uuid.isEmpty() || context.serverCert == null || context.probe
                || !context.streamConfig.getApp().isInitialized()) throw new IllegalStateException();
        idleUuid = uuid;
    }

    public void requireResume(String uuid) {
        if (idleUuid != null || uuid == null || uuid.isEmpty() || context.serverCert == null || context.probe
                || !context.streamConfig.getApp().isInitialized()) throw new IllegalStateException();
        resumeUuid = uuid;
    }

    public StreamRoute route() {
        return context.serverAddress instanceof StreamRoute ? (StreamRoute)context.serverAddress : null;
    }

    // Reuse the resolved launch settings, never the original transport, keys or listener.
    public NvConnection newResume(String uuid, int kbps, StreamRoute route) {
        if (context.probe || (route == null) != (route() == null)) throw new IllegalStateException();
        NvConnection next = new NvConnection(appContext, route == null ? context.serverAddress : route,
                route == null ? context.httpsPort : route.httpsPort,
                uniqueId, context.streamConfig, cryptoProvider, context.serverCert);
        next.requireResume(uuid);
        next.automaticResume = true;
        next.bitrate = kbps;
        return next;
    }

    public boolean resumeRefused() { return resumeRefused; }
    public boolean unreachable() { return unreachable; }
    public boolean localStream() {
        return context.negotiatedRemoteStreaming == StreamConfiguration.STREAM_CFG_LOCAL;
    }

    public synchronized void releaseMouseButtons() {
        for (int buttons = heldMouseButtons; buttons != 0; buttons &= buttons - 1) {
            sendMouseButtonUp((byte) Integer.numberOfTrailingZeros(buttons));
        }
    }

    public synchronized void enableInput(boolean enabled) {
        if (inputEnabled && !enabled) releaseMouseButtons();
        inputEnabled = enabled && ownsBridge && !stopped;
    }

    // Close the gate on the calling thread, before dispatching blocking teardown.
    public synchronized void cancelStart() {
        stopped = true;
        inputEnabled = false;
        NvHTTP http = resumeHttp;
        if (http != null) http.cancelResume();
    }

    public void stop() {
        cancelStart();
        stopBridge();
        Thread thread = startup;
        if (thread != null && thread != Thread.currentThread()) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void stopBridge() {
        synchronized (this) {
            // An old activity may stop after its failed start has already released the bridge.
            if (!ownsBridge) return;
            MoonBridge.interruptConnection();
        }
        synchronized (MoonBridge.class) {
            synchronized (this) {
                if (!ownsBridge) return;
                ownsBridge = false;
            }
            MoonBridge.stopConnection();
            if (diagnostics != null) MoonBridge.enableVideoProbe(false);
            MoonBridge.cleanupBridge();
            connectionAllowed.release();
        }
    }

    public interface Probe {
        boolean allow(ComputerDetails host);
        void measure();
    }

    public synchronized void cancelProbe() {
        stopped = true;
        if (probing) MoonBridge.interruptConnection();
    }

    public enum ProbeResult { BUSY, REFUSED, FAILED, COMPLETE }

    /** Runs on the calibration worker. Only this owner tears down its session. */
    public ProbeResult probe(AudioRenderer audio, VideoDecoderRenderer video, NvConnectionListener listener,
                             Probe probe) throws IOException, XmlPullParserException {
        if (!connectionAllowed.tryAcquire()) return ProbeResult.BUSY;
        try {
            context.probe = true;
            context.connListener = listener;
            context.videoCapabilities = video.getCapabilities();
            if (stopped || !startApp(probe)) return ProbeResult.REFUSED;
            synchronized (MoonBridge.class) {
                synchronized (this) {
                    if (stopped) return ProbeResult.REFUSED;
                    probing = true;
                }
                MoonBridge.enableVideoProbe(true);
                try {
                    if (!startNative(audio, video)) return ProbeResult.FAILED;
                    try {
                        probe.measure();
                    } finally {
                        MoonBridge.stopConnection();
                    }
                    return ProbeResult.COMPLETE;
                } finally {
                    synchronized (this) {
                        probing = false;
                    }
                    MoonBridge.enableVideoProbe(false);
                    MoonBridge.cleanupBridge();
                }
            }
        } finally {
            connectionAllowed.release();
        }
    }

    private InetAddress resolveServerAddress() throws IOException {
        // Try to find an address that works for this host
        InetAddress[] addrs = InetAddress.getAllByName(context.serverAddress.address);
        for (InetAddress addr : addrs) {
            try (Socket s = new Socket()) {
                s.setSoLinger(true, 0);
                s.connect(new InetSocketAddress(addr, context.serverAddress.port), 1000);
                return addr;
            } catch (IOException e) {
                e.printStackTrace();
            }
        }

        // If we made it here, we didn't manage to find a working address. If DNS returned any
        // address, we'll use the first available address and hope for the best.
        if (addrs.length > 0) {
            return addrs[0];
        }
        else {
            throw new IOException("No addresses found for "+context.serverAddress);
        }
    }

    private int detectServerConnectionType() {
        if (route() != null) return StreamConfiguration.STREAM_CFG_LOCAL;
        ConnectivityManager connMgr = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Network activeNetwork = connMgr.getActiveNetwork();
            if (activeNetwork != null) {
                NetworkCapabilities netCaps = connMgr.getNetworkCapabilities(activeNetwork);
                if (netCaps != null) {
                    if (netCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                            !netCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                        // VPNs are treated as remote connections
                        return StreamConfiguration.STREAM_CFG_REMOTE;
                    }
                    else if (netCaps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                        // Cellular is always treated as remote to avoid any possible
                        // issues with 464XLAT or similar technologies.
                        return StreamConfiguration.STREAM_CFG_REMOTE;
                    }
                }

                // Check if the server address is on-link
                LinkProperties linkProperties = connMgr.getLinkProperties(activeNetwork);
                if (linkProperties != null) {
                    InetAddress serverAddress;
                    try {
                        serverAddress = resolveServerAddress();
                    } catch (IOException e) {
                        e.printStackTrace();

                        // We can't decide without being able to resolve the server address
                        return StreamConfiguration.STREAM_CFG_AUTO;
                    }

                    // If the address is in the NAT64 prefix, always treat it as remote
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        IpPrefix nat64Prefix = linkProperties.getNat64Prefix();
                        if (nat64Prefix != null && nat64Prefix.contains(serverAddress)) {
                            return StreamConfiguration.STREAM_CFG_REMOTE;
                        }
                    }

                    for (RouteInfo route : linkProperties.getRoutes()) {
                        // Skip non-unicast routes (which are all we get prior to Android 13)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && route.getType() != RouteInfo.RTN_UNICAST) {
                            continue;
                        }

                        // Find the first route that matches this address
                        if (route.matches(serverAddress)) {
                            // If there's no gateway, this is an on-link destination
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                // We want to use hasGateway() because getGateway() doesn't adhere
                                // to documented behavior of returning null for on-link addresses.
                                if (!route.hasGateway()) {
                                    return StreamConfiguration.STREAM_CFG_LOCAL;
                                }
                            }
                            else {
                                // getGateway() is documented to return null for on-link destinations,
                                // but it actually returns the unspecified address (0.0.0.0 or ::).
                                InetAddress gateway = route.getGateway();
                                if (gateway == null || gateway.isAnyLocalAddress()) {
                                    return StreamConfiguration.STREAM_CFG_LOCAL;
                                }
                            }

                            // We _should_ stop after the first matching route, but for some reason
                            // Android doesn't always report IPv6 routes in descending order of
                            // specificity and metric. To handle that case, we enumerate all matching
                            // routes, assuming that an on-link route will always be preferred.
                        }
                    }
                }
            }
        }
        else {
            NetworkInfo activeNetworkInfo = connMgr.getActiveNetworkInfo();
            if (activeNetworkInfo != null) {
                switch (activeNetworkInfo.getType()) {
                    case ConnectivityManager.TYPE_VPN:
                    case ConnectivityManager.TYPE_MOBILE:
                    case ConnectivityManager.TYPE_MOBILE_DUN:
                    case ConnectivityManager.TYPE_MOBILE_HIPRI:
                    case ConnectivityManager.TYPE_MOBILE_MMS:
                    case ConnectivityManager.TYPE_MOBILE_SUPL:
                    case ConnectivityManager.TYPE_WIMAX:
                        // VPNs and cellular connections are always remote connections
                        return StreamConfiguration.STREAM_CFG_REMOTE;
                }
            }
        }

        // If we can't determine the connection type, let moonlight-common-c decide.
        return StreamConfiguration.STREAM_CFG_AUTO;
    }
    
    private boolean startApp(Probe probe) throws XmlPullParserException, IOException
    {
        NvHTTP h = new NvHTTP(context.serverAddress, context.httpsPort, uniqueId, context.serverCert, cryptoProvider);

        String serverInfo;
        if (resumeUuid != null || idleUuid != null) {
            resumeHttp = h;
            if (stopped) return false;
            try {
                serverInfo = h.getResumeServerInfo();
            } catch (java.net.ConnectException | java.net.SocketTimeoutException |
                     java.net.NoRouteToHostException e) {
                // Verify the current route too. The headset may have moved
                // to a VPN or cellular network since the last good stream.
                unreachable = !stopped && route() == null && detectServerConnectionType() == StreamConfiguration.STREAM_CFG_LOCAL;
                throw e;
            }
        } else {
            serverInfo = h.getServerInfo(true);
        }
        
        context.serverAppVersion = h.getServerVersion(serverInfo);
        if (context.serverAppVersion == null) {
            context.connListener.displayMessage("Server version malformed");
            return false;
        }

        ComputerDetails details = h.getComputerDetails(serverInfo);
        if (resumeUuid != null && !StreamRecovery.matches(resumeUuid,
                context.streamConfig.getApp().getAppId(), details)) return false;
        if (idleUuid != null && !StreamRecovery.idle(idleUuid, details)) return false;
        context.isNvidiaServerSoftware = details.nvidiaServer;

        // May be missing for older servers
        context.serverGfeVersion = h.getGfeVersion(serverInfo);
                
        if (h.getPairState(serverInfo) != PairingManager.PairState.PAIRED) {
            context.connListener.displayMessage("Device not paired with computer");
            return false;
        }

        context.serverCodecModeSupport = details.codecMask;

        context.negotiatedHdr = (context.streamConfig.getSupportedVideoFormats() & MoonBridge.VIDEO_FORMAT_MASK_10BIT) != 0;
        if ((context.serverCodecModeSupport & 0x20200) == 0 && context.negotiatedHdr) {
            context.connListener.displayTransientMessage("Your PC GPU does not support streaming HDR. The stream will be SDR.");
            context.negotiatedHdr = false;
        }
        
        //
        // Decide on negotiated stream parameters now
        //
        
        // Check for a supported stream resolution
        if ((context.streamConfig.getWidth() > 4096 || context.streamConfig.getHeight() > 4096) &&
                (context.serverCodecModeSupport & 0x200) == 0 && context.isNvidiaServerSoftware) {
            context.connListener.displayMessage("Your host PC does not support streaming at resolutions above 4K.");
            return false;
        }
        else if ((context.streamConfig.getWidth() > 4096 || context.streamConfig.getHeight() > 4096) &&
                (context.streamConfig.getSupportedVideoFormats() & ~MoonBridge.VIDEO_FORMAT_MASK_H264) == 0) {
            context.connListener.displayMessage("Your streaming device must support HEVC or AV1 to stream at resolutions above 4K.");
            return false;
        }
        else if (context.streamConfig.getHeight() >= 2160 && !details.fourK) {
            // Client wants 4K but the server can't do it
            context.connListener.displayTransientMessage("You must update GeForce Experience to stream in 4K. The stream will be 1080p.");
            
            // Lower resolution to 1080p
            context.negotiatedWidth = 1920;
            context.negotiatedHeight = 1080;
        }
        else {
            // Take what the client wanted
            context.negotiatedWidth = context.streamConfig.getWidth();
            context.negotiatedHeight = context.streamConfig.getHeight();
        }

        // We will perform some connection type detection if the caller asked for it
        if (context.streamConfig.getRemote() == StreamConfiguration.STREAM_CFG_AUTO) {
            context.negotiatedRemoteStreaming = detectServerConnectionType();
            context.negotiatedPacketSize =
                    context.negotiatedRemoteStreaming == StreamConfiguration.STREAM_CFG_REMOTE ?
                            1024 : context.streamConfig.getMaxPacketSize();
        }
        else {
            context.negotiatedRemoteStreaming = context.streamConfig.getRemote();
            context.negotiatedPacketSize = context.streamConfig.getMaxPacketSize();
        }
        
        //
        // Video stream format will be decided during the RTSP handshake
        //
        
        NvApp app = context.streamConfig.getApp();
        
        // If the client did not provide an exact app ID, do a lookup with the applist
        if (!context.streamConfig.getApp().isInitialized()) {
            LimeLog.info("Using deprecated app lookup method - Please specify an app ID in your StreamConfiguration instead");
            app = h.getAppByName(context.streamConfig.getApp().getAppName());
            if (app == null) {
                context.connListener.displayMessage("The app " + context.streamConfig.getApp().getAppName() + " is not in GFE app list");
                return false;
            }
        }
        
        // Calibration must never fall through to quitAndLaunch. Check the fresh
        // server response again for every trial, even after a successful preflight.
        if (stopped) return false;
        if (probe != null) {
            if (!probe.allow(details) || stopped) return false;
            return h.launchApp(context, details.runningGameId == 0 ? "launch" : "resume",
                    app.getAppId(), false);
        }

        if (resumeUuid != null) {
            return h.launchApp(context, "resume", app.getAppId(), context.negotiatedHdr);
        }

        if (idleUuid != null) {
            // IDs can be reused after the host edits its library.
            NvApp offered = h.getAppById(app.getAppId());
            if (offered == null || !app.getAppName().equals(offered.getAppName()) || stopped) return false;
            if (!StreamRecovery.idle(idleUuid, h.getComputerDetails(h.getResumeServerInfo())) || stopped) return false;
            return h.launchApp(context, "launch", app.getAppId(), context.negotiatedHdr);
        }

        // If there's a game running, resume it
        if (h.getCurrentGame(serverInfo) != 0) {
            try {
                if (h.getCurrentGame(serverInfo) == app.getAppId()) {
                    if (!h.launchApp(context, "resume", app.getAppId(), context.negotiatedHdr)) {
                        context.connListener.displayMessage("Failed to resume existing session");
                        return false;
                    }
                } else {
                    return quitAndLaunch(h, context);
                }
            } catch (HostHttpResponseException e) {
                if (e.getErrorCode() == 470) {
                    // This is the error you get when you try to resume a session that's not yours.
                    // Because this is fairly common, we'll display a more detailed message.
                    context.connListener.displayMessage("This session wasn't started by this device," +
                            " so it cannot be resumed. End streaming on the original " +
                            "device or the PC itself and try again. (Error code: "+e.getErrorCode()+")");
                    return false;
                }
                else if (e.getErrorCode() == 525) {
                    context.connListener.displayMessage("The application is minimized. Resume it on the PC manually or " +
                            "quit the session and start streaming again.");
                    return false;
                } else {
                    throw e;
                }
            }
            
            LimeLog.info("Resumed existing game session");
            return true;
        }
        else {
            return launchNotRunningApp(h, context);
        }
    }

    protected boolean quitAndLaunch(NvHTTP h, ConnectionContext context) throws IOException,
            XmlPullParserException {
        try {
            if (!h.quitApp()) {
                context.connListener.displayMessage("Failed to quit previous session! You must quit it manually");
                return false;
            } 
        } catch (HostHttpResponseException e) {
            if (e.getErrorCode() == 599) {
                context.connListener.displayMessage("This session wasn't started by this device," +
                        " so it cannot be quit. End streaming on the original " +
                        "device or the PC itself. (Error code: "+e.getErrorCode()+")");
                return false;
            }
            else {
                throw e;
            }
        }

        return launchNotRunningApp(h, context);
    }
    
    private boolean launchNotRunningApp(NvHTTP h, ConnectionContext context)
            throws IOException, XmlPullParserException {
        // Launch the app since it's not running
        if (!h.launchApp(context, "launch", context.streamConfig.getApp().getAppId(), context.negotiatedHdr)) {
            context.connListener.displayMessage("Failed to launch application");
            return false;
        }
        
        LimeLog.info("Launched new game session");
        
        return true;
    }

    public void start(final AudioRenderer audioRenderer, final VideoDecoderRenderer videoDecoderRenderer, final NvConnectionListener connectionListener)
    {
        startup = new Thread(new Runnable() {
            public void run() {
                context.connListener = connectionListener;
                context.videoCapabilities = videoDecoderRenderer.getCapabilities();

                String appName = context.streamConfig.getApp().getAppName();

                context.connListener.stageStarting(appName);

                try {
                    if (!automaticResume) {
                        connectionAllowed.acquire();
                    } else if (!connectionAllowed.tryAcquire()) {
                        // A new stream or calibration now owns the bridge.
                        resumeRefused = true;
                        connectionListener.stageFailed(appName, 0, 0);
                        return;
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    connectionListener.stageFailed(appName, 0, 0);
                    return;
                }
                boolean started = false;
                try {
                    if (stopped) return;
                    if (!startApp(null)) {
                        resumeRefused = resumeUuid != null || idleUuid != null;
                        context.connListener.stageFailed(appName, 0, 0);
                        return;
                    }
                    context.connListener.stageComplete(appName);
                    synchronized (MoonBridge.class) {
                        synchronized (NvConnection.this) {
                            if (stopped) return;
                            ownsBridge = true;
                        }
                        try {
                            if (diagnostics != null) MoonBridge.enableVideoProbe(true);
                            started = startNative(audioRenderer, videoDecoderRenderer);
                        } finally {
                            if (!started) {
                                synchronized (NvConnection.this) {
                                    ownsBridge = false;
                                }
                                if (diagnostics != null) MoonBridge.enableVideoProbe(false);
                                MoonBridge.cleanupBridge();
                            }
                        }
                    }
                } catch (HostHttpResponseException e) {
                    resumeRefused = resumeUuid != null && e.getErrorCode() != 503;
                    context.connListener.displayMessage(e.getMessage());
                    context.connListener.stageFailed(appName, 0, e.getErrorCode());
                } catch (XmlPullParserException | IOException | NumberFormatException e) {
                    resumeRefused = resumeUuid != null && (e instanceof javax.net.ssl.SSLPeerUnverifiedException
                            || e.getCause() instanceof java.security.cert.CertificateException
                            || e instanceof XmlPullParserException || e instanceof NumberFormatException);
                    context.connListener.displayMessage(e.getMessage());
                    context.connListener.stageFailed(appName, MoonBridge.ML_PORT_FLAG_TCP_47984 | MoonBridge.ML_PORT_FLAG_TCP_47989, 0);
                } finally {
                    if (!started) connectionAllowed.release();
                }
            }
        }, "Stream startup");
        startup.start();
    }

    private boolean startNative(AudioRenderer audioRenderer, VideoDecoderRenderer videoDecoderRenderer) {
        ByteBuffer ib = ByteBuffer.allocate(16);
        ib.putInt(context.riKeyId);
        MoonBridge.setupBridge(videoDecoderRenderer, audioRenderer, context.connListener);
        return MoonBridge.startConnection(context.serverAddress.address,
                context.serverAppVersion, context.serverGfeVersion, context.rtspSessionUrl,
                context.serverCodecModeSupport,
                context.negotiatedWidth, context.negotiatedHeight,
                context.streamConfig.getRefreshRate(), bitrate,
                context.negotiatedPacketSize, context.negotiatedRemoteStreaming,
                context.streamConfig.getAudioConfiguration().toInt(),
                context.streamConfig.getSupportedVideoFormats(),
                context.streamConfig.getClientRefreshRateX100(),
                context.riKey.getEncoded(), ib.array(),
                context.videoCapabilities,
                context.streamConfig.getColorSpace(),
                context.streamConfig.getColorRange(), route() == null ? 0 : route().handle) == 0;
    }

    public synchronized void sendMouseMove(final short deltaX, final short deltaY)
    {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMouseMove(deltaX, deltaY);
        }
    }

    public synchronized void sendMousePosition(short x, short y, short referenceWidth, short referenceHeight)
    {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMousePosition(x, y, referenceWidth, referenceHeight);
        }
    }

    public synchronized void sendMouseMoveAsMousePosition(short deltaX, short deltaY, short referenceWidth, short referenceHeight)
    {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMouseMoveAsMousePosition(deltaX, deltaY, referenceWidth, referenceHeight);
        }
    }

    public synchronized void sendMouseButtonDown(final byte mouseButton)
    {
        if (inputEnabled && !isMonkey) {
            heldMouseButtons |= 1 << mouseButton;
            MoonBridge.sendMouseButton(MouseButtonPacket.PRESS_EVENT, mouseButton);
        }
    }
    
    public synchronized void sendMouseButtonUp(final byte mouseButton)
    {
        if (inputEnabled && !isMonkey) {
            heldMouseButtons &= ~(1 << mouseButton);
            MoonBridge.sendMouseButton(MouseButtonPacket.RELEASE_EVENT, mouseButton);
        }
    }
    
    public synchronized void sendControllerInput(final short controllerNumber,
            final short activeGamepadMask, final int buttonFlags,
            final byte leftTrigger, final byte rightTrigger,
            final short leftStickX, final short leftStickY,
            final short rightStickX, final short rightStickY)
    {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMultiControllerInput(controllerNumber, activeGamepadMask, buttonFlags,
                    leftTrigger, rightTrigger, leftStickX, leftStickY, rightStickX, rightStickY);
        }
    }

    public synchronized void sendKeyboardInput(final short keyMap, final byte keyDirection, final byte modifier, final byte flags) {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendKeyboardInput(keyMap, keyDirection, modifier, flags);
        }
    }
    
    public synchronized void sendMouseScroll(final byte scrollClicks) {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMouseHighResScroll((short)(scrollClicks * 120)); // WHEEL_DELTA
        }
    }

    public synchronized void sendMouseHScroll(final byte scrollClicks) {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMouseHighResHScroll((short)(scrollClicks * 120)); // WHEEL_DELTA
        }
    }

    public synchronized void sendMouseHighResScroll(final short scrollAmount) {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMouseHighResScroll(scrollAmount);
        }
    }

    public synchronized void sendMouseHighResHScroll(final short scrollAmount) {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendMouseHighResHScroll(scrollAmount);
        }
    }

    public synchronized int sendTouchEvent(byte eventType, int pointerId, float x, float y, float pressureOrDistance,
                              float contactAreaMajor, float contactAreaMinor, short rotation) {
        if (inputEnabled && !isMonkey) {
            return MoonBridge.sendTouchEvent(eventType, pointerId, x, y, pressureOrDistance,
                    contactAreaMajor, contactAreaMinor, rotation);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public synchronized int sendPenEvent(byte eventType, byte toolType, byte penButtons, float x, float y,
                            float pressureOrDistance, float contactAreaMajor, float contactAreaMinor,
                            short rotation, byte tilt) {
        if (inputEnabled && !isMonkey) {
            return MoonBridge.sendPenEvent(eventType, toolType, penButtons, x, y, pressureOrDistance,
                    contactAreaMajor, contactAreaMinor, rotation, tilt);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public synchronized int sendControllerArrivalEvent(byte controllerNumber, short activeGamepadMask, byte type,
                                          int supportedButtonFlags, short capabilities) {
        if (!inputEnabled) return MoonBridge.LI_ERR_UNSUPPORTED;
        return MoonBridge.sendControllerArrivalEvent(controllerNumber, activeGamepadMask, type, supportedButtonFlags, capabilities);
    }

    public synchronized int sendControllerTouchEvent(byte controllerNumber, byte eventType, int pointerId,
                                        float x, float y, float pressure) {
        if (inputEnabled && !isMonkey) {
            return MoonBridge.sendControllerTouchEvent(controllerNumber, eventType, pointerId, x, y, pressure);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public synchronized int sendControllerMotionEvent(byte controllerNumber, byte motionType,
                                         float x, float y, float z) {
        if (inputEnabled && !isMonkey) {
            return MoonBridge.sendControllerMotionEvent(controllerNumber, motionType, x, y, z);
        }
        else {
            return MoonBridge.LI_ERR_UNSUPPORTED;
        }
    }

    public synchronized void sendControllerBatteryEvent(byte controllerNumber, byte batteryState, byte batteryPercentage) {
        if (!inputEnabled) return;
        MoonBridge.sendControllerBatteryEvent(controllerNumber, batteryState, batteryPercentage);
    }

    public synchronized void sendUtf8Text(final String text) {
        if (inputEnabled && !isMonkey) {
            MoonBridge.sendUtf8Text(text);
        }
    }

    public static String findExternalAddressForMdns(String stunHostname, int stunPort) {
        return MoonBridge.findExternalAddressIP4(stunHostname, stunPort);
    }
}
