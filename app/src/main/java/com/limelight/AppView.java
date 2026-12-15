package com.limelight;

import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.List;

import com.limelight.computers.ComputerManagerListener;
import com.limelight.computers.ComputerManagerService;
import com.limelight.grid.AppGridAdapter;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.preferences.XrProfile;
import com.limelight.preferences.StreamSettings;
import com.limelight.ui.AdapterFragment;
import com.limelight.ui.AdapterFragmentCallbacks;
import com.limelight.utils.CacheHelper;
import com.limelight.utils.Dialog;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.launcher.Library;
import com.limelight.launcher.Library.Tab;
import com.limelight.launcher.LibrarySettings;
import com.limelight.utils.DesktopLaunch;
import com.limelight.wired.WiredLink;
import android.widget.Button;
import android.widget.LinearLayout;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import com.limelight.utils.UiHelper;

import android.app.Activity;
import android.app.Service;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.view.ContextMenu;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ContextMenu.ContextMenuInfo;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.AdapterView.OnItemClickListener;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.AdapterView.AdapterContextMenuInfo;

import org.xmlpull.v1.XmlPullParserException;

public class AppView extends Activity implements AdapterFragmentCallbacks, AppGridAdapter.Actions {
    private AppGridAdapter appGridAdapter;
    private String uuidString;
    private ShortcutHelper shortcutHelper;

    private ComputerDetails computer;
    private ComputerManagerService.ApplistPoller poller;
    private List<NvApp> catalogue = Collections.emptyList();
    private Library library;
    private Tab tab = Tab.ALL;
    private final Button[] tabs = new Button[Tab.values().length];
    private Button desktop, steam, resume, wake;
    private TextView empty;
    private AppObject menuApp;
    private ComputerDetails.State lastState;
    private boolean lastBusy;
    private boolean lastAvailable;
    private boolean lastUsb;
    private boolean bound;
    private boolean loaded;
    private boolean loadFailed;
    private String lastRawApplist;
    private int lastRunningAppId;
    private boolean suspendGridUpdates;
    private boolean inForeground;
    private boolean showHiddenApps;
    private HashSet<Integer> hiddenAppIds = new HashSet<>();

    private final static int START_OR_RESUME_ID = 1;
    private final static int QUIT_ID = 2;
    private final static int START_WITH_QUIT = 4;
    private final static int VIEW_DETAILS_ID = 5;
    private final static int CREATE_SHORTCUT_ID = 6;
    private final static int HIDE_APP_ID = 7;
    private static final int XR_PROFILE_ID = 8;
    private static final int FAVOURITE_ID = 9;

    public final static String HIDDEN_APPS_PREF_FILENAME = "HiddenApps";

    public final static String NAME_EXTRA = "Name";
    public final static String UUID_EXTRA = "UUID";
    public final static String NEW_PAIR_EXTRA = "NewPair";
    public final static String SHOW_HIDDEN_APPS_EXTRA = "ShowHiddenApps";

    private ComputerManagerService.ComputerManagerBinder managerBinder;
    private final ServiceConnection serviceConnection = new ServiceConnection() {
        public void onServiceConnected(ComponentName className, IBinder binder) {
            final ComputerManagerService.ComputerManagerBinder localBinder =
                    ((ComputerManagerService.ComputerManagerBinder)binder);

            // Wait in a separate thread to avoid stalling the UI
            new Thread() {
                @Override
                public void run() {
                    // Wait for the binder to be ready
                    localBinder.waitForReady();

                    // Get the computer object
                    computer = localBinder.getComputer(uuidString);
                    if (computer == null) {
                        finish();
                        return;
                    }

                    // Add a launcher shortcut for this PC (forced, since this is user interaction)
                    shortcutHelper.createAppViewShortcut(computer, true, getIntent().getBooleanExtra(NEW_PAIR_EXTRA, false));
                    shortcutHelper.reportComputerShortcutUsed(computer);

                    try {
                        appGridAdapter = new AppGridAdapter(AppView.this,
                                PreferenceConfiguration.readPreferences(AppView.this),
                                computer, localBinder.getUniqueId(),
                                AppView.this);
                    } catch (Exception e) {
                        e.printStackTrace();
                        finish();
                        return;
                    }

                    // Read the cache before polling so it cannot replace a newer catalogue.
                    populateAppGridWithCache();

                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }

                            managerBinder = localBinder;
                            lastRunningAppId = computer.runningGameId;
                            renderLibrary();
                            startComputerUpdates();

                            // Despite my best efforts to catch all conditions that could
                            // cause the activity to be destroyed when we try to commit
                            // I haven't been able to, so we have this try-catch block.
                            try {
                                getFragmentManager().beginTransaction()
                                        .replace(R.id.appFragmentContainer, new AdapterFragment())
                                        .commitAllowingStateLoss();
                            } catch (IllegalStateException e) {
                                e.printStackTrace();
                            }
                        }
                    });
                }
            }.start();
        }

        public void onServiceDisconnected(ComponentName className) {
            managerBinder = null;
        }
    };

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // If appGridAdapter is initialized, let it know about the configuration change.
        // If not, it will pick it up when it initializes.
        if (appGridAdapter != null) {
            // Update the app grid adapter to create grid items with the correct layout
            appGridAdapter.updateLayoutWithPreferences(this, PreferenceConfiguration.readPreferences(this));

            try {
                // Reinflate the app grid itself to pick up the layout change
                getFragmentManager().beginTransaction()
                        .replace(R.id.appFragmentContainer, new AdapterFragment())
                        .commitAllowingStateLoss();
            } catch (IllegalStateException e) {
                e.printStackTrace();
            }
        }
    }

    private void startComputerUpdates() {
        // Don't start polling if we're not bound or in the foreground
        if (managerBinder == null || !inForeground) {
            return;
        }

        WiredLink.restore(this, computer);
        managerBinder.startPolling(new ComputerManagerListener() {
            @Override
            public void notifyComputerUpdated(final ComputerDetails details) {
                // Do nothing if updates are suspended
                if (suspendGridUpdates) {
                    return;
                }

                // Don't care about other computers
                if (!details.uuid.equalsIgnoreCase(uuidString)) {
                    return;
                }

                // Close immediately if the PC is no longer paired
                if (details.state == ComputerDetails.State.ONLINE && details.pairState != PairingManager.PairState.PAIRED) {
                    AppView.this.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            // Disable shortcuts referencing this PC for now
                            shortcutHelper.disableComputerShortcut(details,
                                    getResources().getString(R.string.scut_not_paired));

                            // Display a toast to the user and quit the activity
                            Toast.makeText(AppView.this, getResources().getText(R.string.scut_not_paired), Toast.LENGTH_SHORT).show();
                            finish();
                        }
                    });

                    return;
                }

                boolean available = online();
                boolean usb = available && details.activeAddress instanceof com.limelight.wired.StreamRoute;
                if (lastState != details.state || lastBusy != details.busy || lastAvailable != available || lastUsb != usb
                        || lastRunningAppId != details.runningGameId) {
                    if (!lastAvailable && available && poller != null) poller.pollNow();
                    if (lastAvailable && details.state == ComputerDetails.State.OFFLINE) {
                        runOnUiThread(() -> Toast.makeText(AppView.this, R.string.lost_connection, Toast.LENGTH_SHORT).show());
                    }
                    lastUsb = usb;
                    lastAvailable = available;
                    lastState = details.state;
                    lastBusy = details.busy;
                    lastRunningAppId = details.runningGameId;
                    runOnUiThread(AppView.this::renderLibrary);
                }
                if (details.rawAppList == null || details.rawAppList.equals(lastRawApplist)) return;
                lastRawApplist = details.rawAppList;

                try {
                    updateUiWithAppList(NvHTTP.getAppListByReader(new StringReader(details.rawAppList)));
                } catch (XmlPullParserException | IOException e) {
                    e.printStackTrace();
                }
            }
        });

        if (poller == null) {
            poller = managerBinder.createAppListPoller(computer);
        }
        poller.start(() -> runOnUiThread(() -> {
            if (!inForeground || !online() || loadFailed || isDestroyed() || isFinishing()) return;
            loadFailed = true;
            if (loaded) Toast.makeText(this, R.string.applist_refresh_error_msg, Toast.LENGTH_SHORT).show();
            else renderLibrary();
        }));
    }

    private void stopComputerUpdates() {
        if (poller != null) {
            poller.stop();
        }

        if (managerBinder != null) {
            managerBinder.stopPolling();
        }

        if (appGridAdapter != null) {
            appGridAdapter.cancelQueuedOperations();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Assume we're in the foreground when created to avoid a race
        // between binding to CMS and onResume()
        inForeground = true;

        shortcutHelper = new ShortcutHelper(this);

        UiHelper.setLocale(this);

        setContentView(R.layout.activity_app_view);

        // Headset panels do not always give the user a system back control
        findViewById(R.id.screenBack).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onBackPressed();
            }
        });

        // Allow floating expanded PiP overlays while browsing apps
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setShouldDockBigOverlays(false);
        }

        UiHelper.notifyNewRootView(this);

        showHiddenApps = getIntent().getBooleanExtra(SHOW_HIDDEN_APPS_EXTRA, false);
        uuidString = getIntent().getStringExtra(UUID_EXTRA);
        if (uuidString == null) {
            finish();
            return;
        }
        library = new Library(this, uuidString);
        if (savedInstanceState != null) tab = Tab.values()[savedInstanceState.getInt("tab")];
        configureLibrary();

        SharedPreferences hiddenAppsPrefs = getSharedPreferences(HIDDEN_APPS_PREF_FILENAME, MODE_PRIVATE);
        for (String hiddenAppIdStr : hiddenAppsPrefs.getStringSet(uuidString, new HashSet<String>())) {
            hiddenAppIds.add(Integer.parseInt(hiddenAppIdStr));
        }

        String computerName = getIntent().getStringExtra(NAME_EXTRA);

        TextView label = findViewById(R.id.appListText);
        setTitle(computerName);
        label.setText(computerName);

        // Bind to the computer manager service
        bound = bindService(new Intent(this, ComputerManagerService.class), serviceConnection,
                Service.BIND_AUTO_CREATE);
    }

    private void updateHiddenApps() {
        HashSet<String> hiddenAppIdStringSet = new HashSet<>();

        for (Integer hiddenAppId : hiddenAppIds) {
            hiddenAppIdStringSet.add(hiddenAppId.toString());
        }

        getSharedPreferences(HIDDEN_APPS_PREF_FILENAME, MODE_PRIVATE)
                .edit()
                .putStringSet(uuidString, hiddenAppIdStringSet)
                .apply();

        library = new Library(this, uuidString);
        renderLibrary();
    }

    private void populateAppGridWithCache() {
        try {
            // Try to load from cache
            lastRawApplist = CacheHelper.readInputStreamToString(CacheHelper.openCacheFileForInput(getCacheDir(), "applist", uuidString));
            List<NvApp> applist = NvHTTP.getAppListByReader(new StringReader(lastRawApplist));
            updateUiWithAppList(applist);
            LimeLog.info("Loaded applist from cache");
        } catch (IOException | XmlPullParserException e) {
            if (lastRawApplist != null) {
                LimeLog.warning("Saved applist corrupted: "+lastRawApplist);
                e.printStackTrace();
            }
            LimeLog.info("Loading applist from the network");
            lastRawApplist = null;
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        if (appGridAdapter != null) appGridAdapter.cancelQueuedOperations();
        Dialog.closeDialogs();

        if (bound) {
            unbindService(serviceConnection);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();

        // Display a decoder crash notification if we've returned after a crash
        UiHelper.showDecoderCrashDialog(this);

        inForeground = true;
        library = new Library(this, uuidString);
        renderLibrary();
        startComputerUpdates();
    }

    @Override
    protected void onPause() {
        super.onPause();

        inForeground = false;
        stopComputerUpdates();
    }

    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenuInfo menuInfo) {
        super.onCreateContextMenu(menu, v, menuInfo);

        AdapterContextMenuInfo info = (AdapterContextMenuInfo) menuInfo;
        AppObject selectedApp = (AppObject) appGridAdapter.getItem(info.position);

        menuApp = selectedApp;
        menu.setHeaderTitle(selectedApp.app.getAppName());
        menu.add(Menu.NONE, FAVOURITE_ID, 3, R.string.xrl_favs).setCheckable(true)
                .setChecked(library.starred(selectedApp.app.getAppId()));

        if (online() && lastRunningAppId != 0) {
            if (lastRunningAppId == selectedApp.app.getAppId()) {
                menu.add(Menu.NONE, START_OR_RESUME_ID, 1, getResources().getString(R.string.applist_menu_resume));
                menu.add(Menu.NONE, QUIT_ID, 2, getResources().getString(R.string.applist_menu_quit));
            }
            else {
                menu.add(Menu.NONE, START_WITH_QUIT, 1, getResources().getString(R.string.applist_menu_quit_and_start));
            }
        }

        // Only show the hide checkbox if this is not the currently running app or it's already hidden
        if (lastRunningAppId != selectedApp.app.getAppId() || selectedApp.isHidden) {
            MenuItem hideAppItem = menu.add(Menu.NONE, HIDE_APP_ID, 3, getResources().getString(R.string.applist_menu_hide_app));
            hideAppItem.setCheckable(true);
            hideAppItem.setChecked(selectedApp.isHidden);
        }

        if (XrProfile.name(computer.uuid, selectedApp.app.getAppId()) != null) {
            menu.add(Menu.NONE, XR_PROFILE_ID, 3, getString(R.string.profile_title));
        }
        menu.add(Menu.NONE, VIEW_DETAILS_ID, 4, getResources().getString(R.string.applist_menu_details));

        if (shortcutHelper.canPinGameShortcut()) {
            // Only add an option to create shortcut if box art is loaded
            // and when we're in grid-mode (not list-mode).
            ImageView appImageView = info.targetView.findViewById(R.id.grid_image);
            if (appImageView != null) {
                // We have a grid ImageView, so we must be in grid-mode
                BitmapDrawable drawable = (BitmapDrawable)appImageView.getDrawable();
                if (drawable != null && drawable.getBitmap() != null) {
                    // We have a bitmap loaded too
                    menu.add(Menu.NONE, CREATE_SHORTCUT_ID, 5, getResources().getString(R.string.applist_menu_scut));
                }
            }
        }
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        AdapterContextMenuInfo info = (AdapterContextMenuInfo) item.getMenuInfo();
        final AppObject app = menuApp;
        if (app == null) return false;
        switch (item.getItemId()) {
            case START_WITH_QUIT:
                // Display a confirmation dialog first
                UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                    @Override
                    public void run() {
                        ServerHelper.doStart(AppView.this, app.app, computer, managerBinder);
                    }
                }, null);
                return true;

            case START_OR_RESUME_ID:
                play(app.app, true);
                return true;

            case QUIT_ID:
                // Display a confirmation dialog first
                UiHelper.displayQuitConfirmationDialog(this, new Runnable() {
                    @Override
                    public void run() {
                        suspendGridUpdates = true;
                        ServerHelper.doQuit(AppView.this, computer,
                                app.app, managerBinder, new Runnable() {
                            @Override
                            public void run() {
                                // Trigger a poll immediately
                                suspendGridUpdates = false;
                                if (poller != null) {
                                    poller.pollNow();
                                }
                            }
                        });
                    }
                }, null);
                return true;

            case FAVOURITE_ID:
                toggleFavourite(app.app.getAppId());
                return true;
            case XR_PROFILE_ID:
                openProfile(app.app, false);
                return true;
            case VIEW_DETAILS_ID:
                Dialog.displayDialog(AppView.this, getResources().getString(R.string.title_details), app.app.toString(), false);
                return true;

            case HIDE_APP_ID:
                if (item.isChecked()) {
                    // Transitioning hidden to shown
                    hiddenAppIds.remove(app.app.getAppId());
                }
                else {
                    // Transitioning shown to hidden
                    hiddenAppIds.add(app.app.getAppId());
                }
                updateHiddenApps();
                return true;

            case CREATE_SHORTCUT_ID:
                ImageView appImageView = info.targetView.findViewById(R.id.grid_image);
                Bitmap appBits = ((BitmapDrawable)appImageView.getDrawable()).getBitmap();
                if (!shortcutHelper.createPinnedGameShortcut(computer, app.app, appBits)) {
                    Toast.makeText(AppView.this, getResources().getString(R.string.unable_to_pin_shortcut), Toast.LENGTH_LONG).show();
                }
                return true;

            default:
                return super.onContextItemSelected(item);
        }
    }

    private void updateUiWithAppList(List<NvApp> apps) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            Map<Integer, NvApp> previous = new HashMap<>();
            for (NvApp app : catalogue) previous.put(app.getAppId(), app);
            for (NvApp app : apps) {
                if (previous.remove(app.getAppId()) == null) {
                    shortcutHelper.enableAppShortcut(computer, app);
                    if (online() && !hiddenAppIds.contains(app.getAppId())) appGridAdapter.cache(app);
                }
            }
            for (NvApp removed : previous.values()) {
                shortcutHelper.disableAppShortcut(computer, removed, "App removed from PC");
            }
            catalogue = apps;
            loaded = true;
            loadFailed = false;
            renderLibrary();
        });
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        out.putInt("tab", tab.ordinal());
        super.onSaveInstanceState(out);
    }

    private Button action(int row, String title, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(com.limelight.ui.MoonColors.WHITE);
        button.setBackgroundResource(R.drawable.moon_button);
        float dp = getResources().getDisplayMetrics().density;
        int pad = Math.round(14 * dp);
        button.setPadding(pad, 0, pad, 0);
        button.setMinHeight(Math.round(48 * dp));
        button.setMinWidth(Math.round(48 * dp));
        button.setOnClickListener(click);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMarginEnd(Math.round(6 * dp));
        if (row == R.id.libraryQuick) {
            params.width = 0;
            params.weight = 1;
            params.topMargin = Math.round(6 * dp);
            button.setMaxLines(2);
            button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        ((LinearLayout)findViewById(row)).addView(button, params);
        return button;
    }

    private void configureLibrary() {
        empty = findViewById(R.id.libraryEmpty);
        int[] names = {R.string.xrl_all, R.string.xrl_recent, R.string.xrl_favs};
        for (Tab choice : Tab.values()) {
            tabs[choice.ordinal()] = action(R.id.libraryActions, getString(names[choice.ordinal()]), v -> {
                tab = choice;
                renderLibrary();
                AbsListView grid = findViewById(R.id.fragmentView);
                if (grid != null) grid.setSelection(0);
            });
        }
        Button refresh = action(R.id.libraryActions, "↻", v -> {
            if (managerBinder == null) return;
            loadFailed = false;
            if (poller != null) poller.pollNow();
            Toast.makeText(this, R.string.applist_refresh_msg, Toast.LENGTH_SHORT).show();
        });
        refresh.setMinimumWidth(0);
        refresh.setTextSize(22);
        ((LinearLayout)findViewById(R.id.libraryActions)).setBaselineAligned(false);
        refresh.setContentDescription(getString(R.string.xrl_refresh));
        desktop = action(R.id.libraryQuick, "", null);
        steam = action(R.id.libraryQuick, "", null);
        resume = action(R.id.libraryQuick, "", null);
        wake = action(R.id.libraryQuick, getString(R.string.pcview_menu_send_wol), v -> PcView.doWakeOnLan(this, computer));
        for (Button b : new Button[]{desktop, steam, resume, wake}) b.setVisibility(View.GONE);
        findViewById(R.id.librarySettings).setOnClickListener(v -> {
            if (managerBinder == null) return;
            new LibrarySettings(this, computer, managerBinder.getUniqueId(),
                    DesktopLaunch.findDesktop(library.games(catalogue, Tab.ALL, false))).show();
        });
    }

    public void showAllGames() {
        tabs[Tab.ALL.ordinal()].performClick();
        ((android.widget.HorizontalScrollView)findViewById(R.id.libraryScroller)).fullScroll(View.FOCUS_LEFT);
    }

    private boolean online() {
        return managerBinder != null && computer.state == ComputerDetails.State.ONLINE
                && computer.pairState == PairingManager.PairState.PAIRED
                && computer.activeAddress != null && WiredLink.current(computer);
    }

    private void renderLibrary() {
        if (managerBinder == null || isFinishing() || isDestroyed()) return;
        boolean available = online();
        TextView title = findViewById(R.id.appListText);
        String name = available && computer.activeAddress instanceof com.limelight.wired.StreamRoute
                ? "USB · " + computer.name : computer.name;
        title.setText(available ? name : name + " · " + getString(
                computer.state == ComputerDetails.State.OFFLINE ? R.string.pcview_menu_header_offline
                        : R.string.pcview_menu_header_unknown));
        findViewById(R.id.librarySettings).setEnabled(true);
        for (Tab choice : Tab.values()) {
            Button button = tabs[choice.ordinal()];
            button.setSelected(tab == choice);
            button.setBackgroundResource(tab == choice ? R.drawable.moon_primary : R.drawable.moon_button);
        }
        List<NvApp> visible = library.games(catalogue, Tab.ALL, false);
        List<NvApp> shown = tab == Tab.ALL && !showHiddenApps ? visible
                : library.games(catalogue, tab, showHiddenApps && tab == Tab.ALL);
        appGridAdapter.show(shown, library, hiddenAppIds, available ? lastRunningAppId : 0);
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        empty.setText(!loaded && available ? (loadFailed ? R.string.applist_refresh_error_msg : R.string.applist_refresh_msg)
                : tab == Tab.FAVOURITES ? R.string.xrl_star : R.string.xrl_empty);
        boolean idle = available && !computer.busy && lastRunningAppId == 0;
        quick(desktop, idle ? DesktopLaunch.findDesktop(visible) : null, false);
        quick(steam, idle ? Library.steam(visible) : null, false);
        NvApp running = null;
        if (available && lastRunningAppId != 0) {
            for (NvApp app : visible) if (app.getAppId() == lastRunningAppId) running = app;
            if (running == null) running = new NvApp("app", lastRunningAppId, false);
        }
        quick(resume, running, true);
        wake.setVisibility(Library.canWake(computer) ? View.VISIBLE : View.GONE);
    }

    private void quick(Button button, NvApp app, boolean running) {
        button.setVisibility(app == null ? View.GONE : View.VISIBLE);
        if (app == null) return;
        String name = app.getAppName();
        String label = running ? getString(R.string.applist_menu_resume)
                + ("app".equals(name) ? "" : " · " + name) : name;
        button.setText(String.format("▶  %s", label));
        button.setOnClickListener(v -> play(app, running));
    }

    public void play(NvApp app, boolean resumeOnly) {
        if (!online()) {
            Toast.makeText(this, R.string.error_pc_offline, Toast.LENGTH_SHORT).show();
        } else if (resumeOnly ? computer.runningGameId != app.getAppId()
                : computer.busy || computer.runningGameId != 0) {
            Toast.makeText(this, R.string.xrl_busy, Toast.LENGTH_LONG).show();
        } else {
            ServerHelper.doStart(this, app, computer, managerBinder);
        }
    }

    @Override public void toggleFavourite(int id) {
        library.toggle(id);
        renderLibrary();
    }

    @Override public void editProfile(NvApp app) {
        openProfile(app, true);
    }

    private void openProfile(NvApp app, boolean draft) {
        startActivity(new Intent(this, StreamSettings.class)
                .putExtra(StreamSettings.EXTRA_PROFILE_DRAFT, draft)
                .putExtra(Game.EXTRA_PC_UUID, computer.uuid)
                .putExtra(Game.EXTRA_APP_ID, app.getAppId())
                .putExtra(Game.EXTRA_CODEC_MASK, computer.codecMask)
                .putExtra(Game.EXTRA_FOUR_K, computer.fourK)
                .putExtra(Game.EXTRA_APP_NAME, app.getAppName()));
    }

    @Override
    public int getAdapterFragmentLayoutId() {
        return PreferenceConfiguration.readPreferences(AppView.this).smallIconMode ?
                    R.layout.app_grid_view_small : R.layout.app_grid_view;
    }

    @Override
    public void receiveAbsListView(AbsListView listView) {
        listView.setAdapter(appGridAdapter);
        listView.setOnItemClickListener(new OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> arg0, View arg1, int pos,
                                    long id) {
                AppObject app = (AppObject) appGridAdapter.getItem(pos);

                // Only open the context menu if something is running, otherwise start it
                if (!online() || lastRunningAppId != 0) {
                    openContextMenu(arg1);
                } else {
                    play(app.app, false);
                }
            }
        });
        UiHelper.applyStatusBarPadding(listView);
        registerForContextMenu(listView);
        listView.requestFocus();
    }

    public static class AppObject {
        public final NvApp app;
        public boolean isRunning;
        public boolean isHidden;

        public AppObject(NvApp app) {
            if (app == null) {
                throw new IllegalArgumentException("app must not be null");
            }
            this.app = app;
        }

        @Override
        public String toString() {
            return app.getAppName();
        }
    }
}
