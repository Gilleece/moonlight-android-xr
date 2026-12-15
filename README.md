<p align="center">
  <img src="moonlight-xr-logo-transparent.png" height="200" alt="moonlight-xr-logo"><br>
  <a href="https://ko-fi.com/moonlightxr">
    <img src="https://img.shields.io/badge/ko--fi-support-FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white" height="35" alt="Ko-fi">
  </a>
  <br>
  <a href="https://ko-fi.com/moonlightxr">
    <strong>Support on Ko-fi</strong>
  </a>
</p>

# Moonlight XR

A fork of [Moonlight for Android](https://github.com/moonlight-stream/moonlight-android) that
runs as a native OpenXR application and shows the game stream in stereoscopic 3D on a headset.

The stereo is generated entirely on the headset. A normal mono stream arrives from the PC exactly
as stock Moonlight receives it, a depth model runs on the frame, and a depth image based rendering
shader synthesises a separate view for each eye. Nothing on the PC side changes: no ReShade, no
stereo injector, no side by side transport, no Sunshine modifications. The host does not know it
is feeding a VR client, so this works with any Moonlight compatible host and any game, including
ones no depth buffer injector can reach.

On a headset the app starts in VR with the 3D effect already on, because the stock defaults make
it look broken on a virtual screen. Every part of it is a setting, and turning VR mode off gives
you stock Moonlight behaviour.

## Hardware

Built and tested on Pico 4 Ultra and Quest 3, both Snapdragon XR2 Gen 2, from one APK. On these
the default depth model is now EdgePad on the GPU. ZipDepth and MiDaS remain available.
An existing selection such as ZipDepth or Off is kept when updating.

Quest 2, Quest Pro and Pico 4 are the previous generation, XR2 Gen 1, with much less GPU headroom.
There ZipDepth runs on the CPU from a smaller int8 copy. EdgePad and MiDaS are unavailable.
A first run
starts on a lighter profile: 1440p at 72 fps, 12 depth maps a second and the rooms at low
resolution. A Quest 2 held 90 and 120 Hz with the 3D on in testing; the Quest Pro and Pico 4 are
untested.

Galaxy XR users have reported working 3D streaming. On Android XR the headset gets both
eyes on one projection layer during 3D passthrough. The latest sharpness changes still need
confirmation on a Galaxy XR.

For Steam Frame, see the separate [native community port](https://github.com/simplysanatori/moonlight-xr-steam-frame).

## How it works

    decoder -> SurfaceTexture (external OES texture)
            -> downscale to the model's input and read back, on a stage thread
            -> EdgePad at 512x288 on the GPU, or ZipDepth at 256x256 on the CPU on XR2 Gen 1
            -> averaged over time per texel, started afresh at a scene cut
            -> depth upsampled to quarter resolution, guided by the colour frame
            -> occlusion aware gather warp, one view per eye, then the picture controls
            -> two OpenXR layers, one per eye, flat or curved

Earlier Quest 3 tests measured ZipDepth at about 15 ms per map at idle and 16 ms under a stream,
and MiDaS at about 24 ms. EdgePad still needs its own on-device timings. Inference runs on a
separate thread at a set number of maps per second, 20 by default. The warp costs
about 1.3 ms of GPU time a frame at 1080p and 4.7 ms at 4K on a Quest 3.

The display follows the stream. The headset is asked for the stream's own frame rate, or failing
that the lowest whole multiple of it that it offers (120 Hz for a 60 fps stream), or the nearest
rate above. If the headset falls behind with the 3D on, a governor halves the depth rate first and
only then steps the display down, never below 72 Hz, and raises the depth rate again once things
settle.

The three rooms are baked meshes with ASTC compressed textures, loaded when picked and drawn for
each eye behind the picture, which lights them.

## What to expect

This is an honest 3D effect, not a native stereo renderer, and it has limits worth knowing before
you build it:

- **Separation is deliberately conservative.** Each model starts on its own separation, 0.6
  percent of frame width for EdgePad and ZipDepth and 0.5 for MiDaS. Higher values
  were tested blind and produced no more perceived depth while causing eye strain and worse edge
  artifacts. The Strong preset is there if you want more anyway.
- **Silhouettes against high contrast backgrounds show some smearing.** A mono frame does not
  contain the pixels a second eye needs behind a foreground object, so that region is stretched.
  It is most visible on hard edges such as a hillside against bright sky, and largely invisible
  in ordinary content.
- **Depth lags the picture by roughly 50 ms.** The depth map is re-snapped onto each frame's
  colour edges, so this shows up as depth values being slightly stale rather than as misaligned
  edges.

## What’s new in 0.5

Choose **What’s new · 0.5** above the Android PC list. Pick a topic to see the controls and what you need
before you start. Try **Desktop** to split one stream across screens,
**Shortcuts** to put PC commands on your wrist, or **Diagnostics** to track
down uneven playback. **Comfort** covers wrist glance and keyboard layouts.

Use the arrows to browse, **Topics** to jump to another feature, or **×** or
**Close** to return. Back from a topic opens the index. Opening the guide or
dismissing the invitation hides the banner for this edition. Reopen it any time
in **Settings → About → What’s new**. The guide works offline, including before pairing.

## In the headset

### Android game library

Pair a PC and select it to open its games in the Android panel. With automatic
Desktop launch enabled, long-press the PC and select **All games** to browse.

- Select a cover to play. Scroll through the library or use **↻** to refresh.
  **Desktop** and **Steam Big Picture** appear as quick actions when available.
- Select the gear below a cover to edit its [game profile](#game-profiles).
  A highlighted gear means the game has streaming overrides.
- Use **☆** to add a favourite and **★** to remove it. **Recent** remembers up to 20
  successfully connected games per PC, including Android launches. Removing a PC clears
  its favourites and history on this device.
- **Resume Session** reconnects to the running app. Select a different cover to
  see the option to quit the current session and start another game. Moonlight
  asks for confirmation before switching.
- For an offline PC, choose **All games** from the PC menu to browse cached games.
  **Send Wake-On-LAN request** needs a saved MAC address and a PC configured to
  wake. Wait for the PC to come online, then select a game.
- Open **Streaming** for [wired streaming](#wired-streaming), [calibration](#streaming-calibration),
  measured presets and **Use global settings**. **Edit global settings** controls
  resolution, frame rate, bitrate, codec and recovery. **Save** keeps the bitrate
  shown. **Cancel** discards the edits.

With VR mode enabled, launching or resuming opens an immersive stream.
Confirm **Exit** during the stream to return to the Android PC list.

### Virtual multi-monitor desktop

Use one wide PC desktop as two or three virtual screens. **All screens show regions
of the same stream.** Moonlight XR uses one decoder, one connection and one host
pointer. The PC still sees its original desktop. Streaming separate host monitors
is a future extension.

1. For two 16∶9 workspaces, try a 3840 × 1080 desktop and a matching stream if
   your host, headset and network support it. Open **Streaming → Desktop → Game profile**
   to choose this resolution just for Desktop. Android also accepts custom sizes.
   Changing a layout leaves the stream settings alone.
2. In **Streaming → Desktop**, select a layout and launch or
   resume the host’s Desktop entry. You can also open **Cog → Desktop** during
   any ordinary XR stream. **Work** starts with two flat screens. **Gaming**
   starts with three curved screens where supported. Select **2** or **3** under
   **Screens** to switch counts. Two screens always split the picture in half.
   Three use equal thirds for Work and a wider middle half for Gaming.
3. Point below any region to move it by its bar. Pull a corner to resize it.
   Choose **Desktop → Edit screen → 1, 2 or 3** to open the Screen controls for
   that region, including curve, distance, height, tilt and rotation. **Reset**
   on Screen restores just that region. Numbers follow source order from left to
   right, even after moving the screens. If they overlap, the selected one is on top.
4. Point or drag across the joins as on one desktop. In a gap the cursor stays
   at its last position until the ray reaches another region. You can release a
   drag there. For a stationary workspace, turn off **Head locked** in Display.

The four arrangements save automatically on this device for the selected PC.
Each host app remembers which one to open. **Single** restores the original
screen and keeps the saved layouts. If controls are out of reach, choose Single
in the Android library before opening Desktop again.

Use Black void or Passthrough for free placement. A saved split starts in the
void if a room was selected. Choosing a room or turning 3D on returns to Single.
A split pauses 3D conversion. Packed stereo sources (SBS or top/bottom) need a
switch to a 2D source first. Without cylinder support all regions are flat.

### Pointing

The controllers work as a mouse. Point at the screen and a laser appears, the trigger is left
click, A or X right click, and the thumbstick scrolls. It wakes on deliberate movement rather than
on any nudge, and retires itself after five seconds of stillness unless pointer sleep is off.
The thumbstick click turns pointing off for a game that needs the mouse itself. For lightgun games
the ray button on the bar hides the beam and keeps the dot where it lands, and "Show the
controllers" in the settings draws a simple controller in each hand.

Put the controllers down and your hands point, with a pinch to click. Three quick pinches of thumb
and index finger on either hand lock the hands out, so a stray pinch does not click, and the same
triple pinch unlocks them; the first two pinches of a lock still reach the PC as clicks. On a
headset with eye tracking you can point by looking and click with a pinch.

### The bar

Hover under the picture and a row of buttons appears either side of the move bar. From the left:

| Button | What it does |
| --- | --- |
| Head aim | Head aim on or off for the session. Only there while the screen is head locked outside a room |
| Gamepad | Switches the controllers between the pointer and gamepad mode |
| Exit | Ends the stream, after a prompt |
| Environment | Opens the environment picker |
| Move bar | Drag it to move the screen around in 6DOF |
| Cog | Opens the settings panel |
| Keyboard | Opens a keyboard that types into the PC |
| Ray | Hides or shows the controller ray for the session |
| 3D | Switches between 2D and 3D for the session. Not there when the 3D mode is off |

Hover any corner of the screen and a bracket appears to resize it. Either grip or trigger holds a
handle, since apps disagree about which one should. A fresh install puts a 3 m wide screen 3 m
away, about 53 degrees, and where you leave it is where it will be next time. Recentring the
headset turns the screen to face you and keeps its distance, size, curve and head lock.

### The settings panel

The cog opens a panel with six tabs. Everything on it applies at once and is saved, apart from
the rows that do what a bar button does, which last for the session.

| Tab | Rows |
| --- | --- |
| Screen | Distance, height, tilt, rotate, curve and size; head aim's sensitivity and dead zone, live while the screen is head locked; Reset |
| Display | Sharpen (Quality), supersample (Off), stats and diagnostics, head locked, head aim, controllers (pointer, gamepad, motion aim and shortcuts), pointer sleep, ray, controller model, click sound, glow, screen light and the glow level |
| 3D | Comfort, Balanced and Strong presets, the depth and convergence tracks, 3D on or off for the session, Reset |
| Picture | Brightness, contrast, gamma and saturation, each marked where the picture is as streamed; Reset |
| About | The version and commit, where the log is, a Ko-fi sheet with a QR code to scan with your phone, and Report a problem |
| Desktop | Single, Work or Gaming, two or three screens, and which region to edit |
| Room | Takes the Screen tab's place while a room is up: the room's brightness, glow, light level and picture size, kept per room, and the screen light that throws the picture's light over it |

The depth model itself is chosen in the 2D settings, since it is settled when a session starts.

### Environments

The button to the left of the move bar opens the picker: passthrough, an empty black void, and
three 3D rooms that hang the screen for you, the Home Theater, the Grand Cinema and Synthwave. In
the Home Theater and Synthwave the picture's corners resize it, from a quarter to all of the room's
screen; the Grand Cinema keeps its screen whole. Passthrough is in the picker as well as in the
settings, so it can be switched mid stream, and the "Environment" setting picks what a session
starts in.

### Motion aim

Choose **Settings → Display → Controllers → Motion aim** while streaming. Release
the controls and centre the sticks. Turn the right controller to look around.
You can rest your arm and aim from your wrist, even away from the picture.
Translation and roll have no effect. The PC receives relative mouse motion
across the whole stream, independent of resolution, crop and desktop layout.

**Click either stick to return to the pointer** and reach the panels. The usual
gamepad shortcut still switches to gamepad mode. Its next use returns to the
pointer. If you chose the two-stick shortcut, click just one stick to leave
motion aim. Enable the controller pointer in VR Settings to use it after leaving.
Head aim, head pointing and the absolute ray pause during motion aim.

| Default control | Action |
| --- | --- |
| Right trigger | Left mouse button |
| Right grip (RG) | Hold the clutch to reposition your wrist without moving the mouse. You can keep dragging or walking. |
| Left trigger | Right mouse button |
| Left grip (LG) | Hold for precision at 40% sensitivity without acceleration |
| Left stick | W, A, S, D, including diagonals |
| A, B, X, Y | Space, R, E, Esc |

**Calibrate for a game.** Select the gear below its cover. Under **Startup input
mode**, select **Motion aim** to start in that mode. Open the separate **Motion aim**
row to tune sensitivity and bindings, then **Save**. You can also long-press the
game and choose **Game profile → Motion aim**. The global startup choice is in VR Settings.

- Choose your aim hand first. Switching hands mirrors the controls. Edit X and Y
  sensitivity separately, then try small and fast turns in the game. Begin with
  acceleration at zero. Increasing it adds speed on fast turns. Raise the dead
  zone if a steady hand still moves the view.
- During play, hold the clutch and flick the **aiming hand’s** stick up or down
  to change both sensitivities by one pixel per degree. Flick right or left to
  change acceleration by ten percentage points. Centre the stick between steps.
  The readout shows the new values. Each adjustment saves for this PC and game.
- Select a trigger, grip, face button or movement direction to remap it. Choose
  **Precision + Mouse 2** to slow down while holding the right mouse button.
  **↓ Second controller bindings** copies the pointer profile’s face buttons,
  trigger and directions onto the movement hand. Both stick clicks stay reserved.
  The pointer bindings remain unchanged.
- **Reset** inside Motion aim restores this game's calibration and bindings.
  Templates, Copy from game, Reset streaming and removing a VR snapshot keep
  them. Removing the paired PC clears them.

Use tracked controllers with clickable sticks. If tracking, focus or the stream
is interrupted, release buttons and centre both sticks before continuing.
Automatic recovery keeps the live mode. The first tracked pose sets a fresh
starting point. For the quickest trigger response, use the default menu and
grip shortcut. The four-control shortcut briefly delays triggers and grips.

### Gamepad mode and head aim

Gamepad mode turns the two controllers into one Xbox controller on the PC: the sticks, A, B, X and
Y, the triggers, the grips as bumpers, the stick clicks and the left menu button as Start, with the
PC's rumble on the controllers. Tap left Menu for Start. Hold Menu and use the left stick for
the D-pad, X for Back or Y for Guide. Start is sent when Menu is released on its own.
Pointer mode is the default. Choose **Startup input mode** in VR Settings or a game profile
to start in gamepad mode. Switch during play with the gamepad button, the Display tab or
the controller shortcut, by default holding the left menu button and the left grip. In gamepad mode the
controllers cannot reach the panels, but hands and eyes still can.

#### Set up a gamepad for one game

Select the gear below the cover and open **Startup input mode**. Choose
**Gamepad mode** to start there, or **Inherit** to follow VR Settings. Open
**Gamepad controls** to edit the controls for any startup mode. Choose **Save**
to keep the draft or **Cancel** to discard it. Long-pressing the game and choosing
**Game profile → Gamepad controls** saves individual changes immediately.
Start a new session to load the changes.

| Control | What to try |
| --- | --- |
| Buttons | Choose X, Y, A, B, either grip (LG/RG), stick click (L3/R3) or trigger (LT/RT). Pick an Xbox button, a trigger, Mouse 1/2/3 (left/right/middle) or Off. A digital button mapped to a trigger gives full travel. Several sources can share an output. |
| Dead zone | Each stick inherits the normal gamepad dead zone. Override it independently from 1–40% to stop drift. Leave some margin for the stick to return to rest. |
| Response | Linear keeps the original travel. Precise softens small movements. Fast reaches higher output earlier. Both keep full travel at the edge. |
| Threshold | LT and RT start above 13% by default. Set each from 5–95%. Analogue destinations keep the original travel. Buttons release below the press point to reduce chatter. |
| Gyro aim | Choose On for continuous aim or LT to aim while squeezing the physical left trigger. Use **Motion aim** to choose the hand and adjust sensitivity, acceleration and angular dead zone. Only the rotation settings carry over. LT still performs its button assignment. Choose Off for that assignment to use LT solely for aiming. |
| Stick to mouse | Choose L or R. That stick moves the mouse instead of a gamepad axis. Speed is 200–4,000 pixels per second at full tilt. Stick clicks remain independent. |
| Vibration | Set left and right strength independently from 0–100%. The PC supplies low rumble on the left and high on the right when the game and runtime support it. |

For example, try the right stick as a mouse with Precise response, RT as Mouse 1
and LT as Mouse 2. Enable LT gyro aim for small adjustments. The two movements
combine into one relative mouse move across the whole stream. Head aim and
absolute pointing pause while either aiming option is enabled in gamepad mode.
Some games switch input prompts or ignore mixed mouse and gamepad input.
Turn both aiming options off and use Xbox destinations for those games.

**Transfer controls.** Export to clipboard copies the current controls, including
unsaved edits, as a short text code. Paste it into a note to keep it. Copy the
code to the receiving device's clipboard and choose **Import from clipboard**.
Review Tuning and Buttons before accepting. If you opened a draft, choose **Save**. A missing,
damaged or unsupported code leaves the current controls alone. The code omits
PC and game details, startup, motion calibration, keyboard bindings and shortcuts.
Inherited zones use the destination's settings. Reset in this editor restores
only this game's pad defaults. Streaming templates, Copy from game and Reset
streaming leave pad controls intact. Removing a PC clears its game profiles.

**After switching, tracking loss or an interruption**, bring the controllers
back into view, release every control and centre both sticks. A still-held
control can keep the whole pad paused. The Menu layer and mode shortcuts use
physical controls even after remapping. Press Menu first for the Menu and grip
shortcut. During automatic reconnection the recovery notice owns the triggers.
The live mode returns after recovery. If the connection fails before a release
reaches the PC, check the game's input state when you reconnect.

#### Head aim and pointer bindings

Head aim is for first person games. With the screen locked to your head, turning your head moves
the mouse the way a game's look control does, and the controller pointer still nudges it on top.
Tune its sensitivity together with the game's own until the view turns as far as your head does.

For desktop use, enable **Head pointer on a stationary screen**. Look at the point on the
screen you want to reach and click with the controller. A controller aimed directly at the
picture takes precedence. The head aim button pauses or resumes head pointing for this session.

**Second controller bindings** lets you choose the left or right controller for keyboard and
mouse buttons while the other points. It starts off. Map the two face buttons, trigger, stick
click and four stick directions. Gamepad mode takes over both controllers.

The pointer has a white centre with a dark outline. Hand input briefly holds a pinch target
steady as the fingers close. Eye tracking waits for gaze to settle before highlighting a control.
To move the keyboard or settings panel, point at it with a controller and hold the grip while
turning. Recentring brings open panels back with the screen.

### The keyboard

The keyboard's Fn key opens a sheet with Esc, F1 to F12, Tab, Insert, Delete, Home, End, Page Up,
Page Down, the arrows, and Ctrl, Alt and Win, which stay held until the next key.
Enable **Send keyboard characters as text** to type the characters shown on the keys when the
PC uses a different layout. Shortcuts and navigation still send key events. Leave this off for
games that expect key presses.

Choose a **Keyboard layout** under **Screen, keyboard and comfort**. International layouts
use text for ordinary characters. QWERTY, AZERTY, QWERTZ, Russian, Ukrainian, Korean and
Japanese kana are available. The symbols sheet keeps the number row in every layout.

- Press with either hand. Hold a letter for about half a second, release, then choose an
  accented variant from the top row. Backspace cancels the selection.
- Double-tap Shift for capitals or choose Caps on Fn. Fn also has a Shift modifier for
  shortcuts such as Shift+Tab. Backspace, Space, Delete and navigation keys repeat while held.
- The Japanese layout has two kana pages. Hold a kana for katakana and voiced forms.
  There is no kanji conversion. Korean letters compose into Hangul syllables and commit at
  word boundaries or after a pause. Backspace can undo a stroke during composition.

### PC shortcut deck

Open **Cog → Display → Controllers → Shortcuts** from any screen in a live XR
stream. In motion aim, hold left Menu alone for 0.8 seconds and choose
**Shortcuts** at the top of Diagnostics. From gamepad mode, switch back to the
pointer first. The game keeps running. The deck takes over XR input until
you close it with **×**. Release the controls and centre the sticks to resume.

* Choose **1**, **2** or **3** for nine buttons per page. The first two start
  with editing and navigation shortcuts. The third starts empty. A **+** opens
  the editor. A shortcut goes to the active window on the PC, even when you
  open the deck on a different region of the desktop.
* Grip and move the floating panel, or raise a hand and choose **L · Wrist** or
  **R · Wrist**. Use the opposite hand to point and pinch or pull the trigger.
  With controllers the deck follows the tracked controller. The panel carries
  the clock while the separate wrist clock is hidden. If tracking is unavailable
  the deck can return to floating. Select the wrist again to retry.
* Choose **Edit** and a button. Set **Label** with the local letter pad, choose
  an icon and **Key**, then add any combination of Ctrl, Alt, Shift and Win.
  Choose **Key —** for modifiers alone. Labels can be left blank. Shortcuts
  send virtual keys even with text typing enabled. Punctuation uses US key
  positions and the result depends on the host keyboard layout.
* **Tap** sends the chord once when you release on the same button. **Hold**
  sends it on press and keeps it down until you release or point away. The
  host may repeat held keys. Moving off a Tap button cancels it. A Hold may
  already have acted. Test new combinations in a safe window first.
* **Save** applies one button. **Cancel** discards its draft. Use **Clear**
  then **Remove** to empty a slot. **Reset all pages** asks for confirmation.
  Choose **Done** to use the deck. Editing stays local and uses the larger
  floating panel.

The pages, current page and choice of wrist or floating are saved on the
headset for this PC and game. Floating opens by the current screen each time.
Copying or resetting streaming settings leaves shortcuts alone. Removing the
PC clears its decks. Sleep, focus loss and recovery cancel shortcuts without
replaying them. If the connection has already failed, the PC may miss a key
release and must clear held input when the client disconnects.

### Streams that already contain two views

Choose **Realtime 3D mode** before connecting. Use **Half SBS** for two horizontally squeezed
views, **Full SBS** for two full-width views, or **Top and bottom** for two vertically squeezed
views. The left eye comes first or on top. Use **Swap eyes** for the other order. These modes
skip depth estimation. The 3D button in the headset switches back to the whole unsplit desktop
so you can navigate menus. This works with stereo input from a PC on an XR headset.

### Taking the headset off

Take the headset off for up to a minute and the stream waits with audio muted and input paused.
Put it back on and a healthy connection continues immediately. If the minute runs out, Moonlight
disconnects the stream and waits for you to return before trying to resume the running game.
Turning off **Keep the stream for a minute when the headset is taken off** ends the session on
removal instead.

### Reconnecting to a game

**Basic Settings → Reconnect automatically** is on by default. If a stream drops, Moonlight
checks the paired PC and running game before each attempt. It never quits or relaunches a game
during recovery. Your screen placement, room, picture controls and input mode stay in the live
OpenXR session. The flat player can reconnect too. Calibration runs do not reconnect.

- The headset shows the attempt number and seconds until the next try. Release the triggers,
  then hold the **left trigger** to cancel. With hand tracking, hold a left pinch. On a flat
  screen, choose **Cancel** or press Back. Cancelling leaves the game on the PC.
- After two failed attempts, the countdown offers a lower bitrate. Hold the **right trigger**
  or a right pinch, or select **Try** on the flat screen. This halves the bitrate for the
  rest of the session, down to 1 Mbps. Ignore the offer to keep your original rate. Neither
  choice changes your game profile, PC preset or global settings.
- If your PC supports Wake-on-LAN, you can opt in under **Basic Settings**. Moonlight sends
  one wake request per outage when a local PC with a known MAC address stops responding.
  The PC still needs to have the same game running after it wakes.

Moonlight tries up to eight times, waiting 1, 2, 4, 8 and then 12 seconds between attempts.
Connection time is separate. If the host ends the game, refuses the session or starts another
game, recovery stops. If the network stays down, the host address changes, or the headset closes
the app, return to the PC list and long-press the PC to choose **Resume Session**. A new OpenXR
session uses your saved VR settings.

## Settings

Whatever can change live sits on the panel in the headset. The 2D settings keep what has to be set
before a session starts, and a few that are in both places.

### Wired streaming

Pair over your normal network once. For a direct cable connection you need a headset
that offers USB networking (NCM) to Android apps, a USB data cable and a PC with a
working USB network adapter. Moonlight uses Android 13 or later for network-specific
discovery. USB charging, file transfer and PC VR Link alone cannot carry this stream.
Support depends on the headset software and PC drivers.

1. Connect the cable directly. Long-press a paired PC and choose **Wired streaming**
   or open **Streaming → Wired streaming** in the library. Enable **Automatically
   connect USB for this PC** once, or choose **Connect USB** for this visit.
   Approve a system prompt if one appears. The request can take over other USB networking.
2. Check that a new network adapter appears on the PC. Enable IPv6 for that adapter
   and IPv6 streaming in Sunshine or Apollo. Allow the host and mDNS on this link in
   the PC firewall. Restart the host if needed. Keep the headset app in front.
3. Wait for **Online** on the USB sheet. Moonlight checks the pairing certificate and PC identity.
   Return to the library and look for **USB** beside the PC name before starting
   or resuming a game. The USB interface name appears
   on connection and under **Diagnostics → Network**. The ↓ figure is Android’s
   reported link rate. Use the live video rate, latency and packet gaps to judge
   stream quality.

**Streaming calibration** on the library’s USB sheet opens the Android preview. The same
[calibration steps](#streaming-calibration) apply. USB tests include targets up to
90 Mbps. Select a measured preset under **Streaming** while USB is selected. Results,
Apply, Use global settings and Reset are separate for wired and ordinary streams on
each PC. Explicit game settings still take priority.

Automatic connection remembers one PC. The next time you open the PC list or its
library, Moonlight requests the link again. While it looks for the cable, the normal
network stays available. **Connect USB** requests a wired connection for this visit
and waits for verification before allowing a launch. Select **Off** to release the
request and turn off automatic USB for that PC.

Leaving the app releases the request after a short grace period,
except during the stream’s headset hold. If permission was denied or no adapter
appears, check the cable and device support and select **Connect USB** again.
If discovery fails, check that the host advertises its service over IPv6 on the
USB adapter and that this is the paired PC.

If the cable comes out, plug it back in during the [reconnect countdown](#reconnecting-to-a-game).
With **Reconnect automatically** enabled, you can also turn on Wi-Fi fallback in the USB
sheet after requesting the link. This is off by default. It requires unmetered Wi-Fi and
a saved private IPv4 address on that same subnet. VPN and mobile routes are excluded.
Only an established session can switch, with a fresh check of the same running game.
The stream keeps its current settings, including any temporary bitrate reduction.
Replugging does not interrupt a healthy Wi-Fi stream. Exit and resume to switch back
immediately. Calibration and initial launches never switch to Wi-Fi on failure.

### Streaming calibration

Long-press a paired PC and choose **Streaming calibration**. Finish any active host session
first. On the PC, leave a fast-moving video playing full screen. Pick **Start calibration**
and keep the headset on. You’ll see a live preview as Moonlight opens the host’s **Desktop**
app and streams it several times. Allow about two minutes and a few hundred MB of data.
The host may change display settings. The preview is silent on the headset and ignores
controller input. Moonlight briefly moves the pointer to wake the display at each connection.
Calibration leaves Desktop open. Use **Quit Session** in the PC menu before a new test.

| Preset | What it favours |
| --- | --- |
| Competitive | Short response time and high frame rate |
| Balanced | Smooth motion with room for changes in the connection |
| Maximum Quality | The most detail the link and decoder sustained |

Each card shows a tested resolution, frame rate, target bitrate and codec. Several presets
can pick the same mode. **View Details** compares H.264, HEVC and AV1 where supported.
It shows the received video rate, decoded frames per second, decoding time, round-trip
latency (RTT), variation and loss. Packet loss counts gaps in the video packet sequence
before error correction. Frame loss counts missing video frames after recovery. The test
measures video delivery and decoding in a 2D panel. VR rendering, depth effects and game
performance can still affect smoothness. A static desktop can give too little data to rank.

**Apply to this PC** uses the selected SDR preset for future streams from that PC.
The normal frame pacing and host negotiation still apply. Results stay on this device,
separate from the applied preset. Rerunning, cancelling or leaving without applying keeps
your selection. **Use global settings** restores your manual settings, including HDR and
custom resolutions. **Reset** also clears this PC’s results. Calibration ignores game profiles. Applying or resetting a preset keeps game overrides.

### Game profiles

Select the gear below a cover to make several changes together. **Save** keeps
the draft. **Cancel** or Back discards it. Alternatively, long-press a game and
choose **Game profile** to save individual choices immediately or open its separate
VR settings. Settings are local to this device, paired PC and host app ID. They
apply on the next launch or manual resume, including shortcuts. Editing never starts
a stream.

Choose resolution, FPS, bitrate, codec, frame pacing and startup input independently.
Each row shows where its value comes from. **This game** wins over a compatible applied
**PC preset**, then **Global settings**. Choose **Inherit** to follow future changes.
For example, set just the bitrate to 25 Mbps and the game will still follow the PC’s
resolution, FPS and codec. Changing resolution or FPS leaves the bitrate alone.

- **Templates** offers fixed starting points. Competitive uses 1080p at 90 FPS and
  24 Mbps with lowest latency. Balanced uses 1440p at 60 FPS and 30 Mbps. Maximum
  Quality uses 4K at 60 FPS and 65 Mbps. Both use balanced pacing. All three inherit
  codec and startup input. Use calibration for recommendations measured on your link.
- **Copy from game** replaces the six choices with another game’s overrides on this
  PC. Inherited fields stay inherited. The copy and original can then be edited independently.
- **Reset streaming** removes all six overrides for this game. VR settings and desktop
  layouts stay intact. Removing the PC clears its streaming overrides.

A compatible PC preset retains its SDR setting. An unavailable preset falls back to
global values under your game overrides. Pacing and startup input inherit from global
settings. Host, decoder and display limits still apply. Startup mode affects XR controllers
only. Live mode switches last through automatic retries and the headset hold.

Open **Game VR profile** inside the Android game profile to customise screen, depth,
picture, controller bindings or **Swap eyes**. The first visit copies your VR settings.
In-session changes such as repositioning and depth strength then save with that game.
**Remove game VR profile** returns those controls to global settings and keeps streaming
overrides and desktop layouts.

### Screen, keyboard and comfort

Open this section in VR Settings or a game profile before starting the stream.

- Pick a width of 2, 3 or 5 metres to reset the screen position outside rooms. The automatic
  aspect ratio follows the visible image after cropping. You can also force a preset or enter
  a ratio such as 21:9. Clear the custom field to use the preset again. Each edge can be
  cropped by up to 40%. The pointer follows the visible area.
- Round the screen corners or enable **Edgeless screen** to fade into the surroundings.
  **Smoother screen glow** softens the existing glow. **Panel opacity** adjusts the settings,
  keyboard and environment picker.
- **Remove green background** keys green pixels out of the stream in passthrough. Green
  game elements can disappear too. Test with a green background on the host.
- With hand tracking enabled, turn either palm towards your face for **Wrist glance**.
  The strip shows the time, headset battery and elapsed stream duration.
- **Stabilise depth** damps small fluctuations while giving large changes less history.
  **Reduce high-contrast smearing** favours the background on stretched edges, which can
  lose some fine detail. Both are optional for estimated 3D. The offline comparison tool
  accepts `--edge-guard` for the latter.
- **Adaptive rendering quality** uses the display governor on runtimes with refresh-rate
  control. Under sustained load it renders rooms at three quarters of their usual dimensions
  and reduces depth refinement. It restores full quality after four healthy sampling windows.
  The screen image keeps its resolution.

**VR Settings**

| Setting | Default | Notes |
| --- | --- | --- |
| Stream in VR | on | Immersive OpenXR session instead of a flat panel, and the only mode with the 3D effect |
| Controllers as a mouse | on | |
| Pause the pointer when the controller is still | on | Off keeps the pointer up, so the thumbstick scrolls with it off the screen |
| Show the controller ray | on | Off for lightgun games. The dot stays where the beam would land |
| Show the controllers | off | A simple controller drawn in each hand. Not in passthrough, nor while your hands are tracked |
| Head aims the mouse | off | Only while the screen is head locked, outside a room |
| Head aim sensitivity | 8 px per degree | |
| Head aim dead zone | 2 degrees per second | Slower turns send nothing, so tracking jitter does not move the mouse |
| Head pointer on a stationary screen | off | Point at the desktop by turning your head |
| Send keyboard characters as text | off | Helps with different PC keyboard layouts |
| Second controller bindings | off | Choose a hand and assign its buttons in pointer mode |
| Show refresh rate changes | on | Turn off to hide only the Hz notices |
| Startup input mode | Pointer mode | Choose Gamepad mode to start with the controllers as one Xbox pad |
| Gamepad mode shortcut | Hold the left menu button and left grip | Or press both thumbsticks, or squeeze both triggers and both grips, though those controls then reach the game a moment late |
| Click when a panel is pressed | on | |
| Look to point | on | Headsets with eye tracking |
| Hand tracking | on | |
| Passthrough mode | off | Show your room behind the screen. Costs performance, turn it back off if the stream suffers |
| Environment | Black void, or passthrough with Passthrough mode on | What surrounds the screen when a session starts. Picking one in the headset changes this too |
| Realtime 3D mode | EdgePad, or ZipDepth on XR2 Gen 1 | Also offers packed stereo input and Off for a flat stream. Debug builds add test patterns |
| Environment Res | Standard | How sharply the rooms render. Low on Quest 2, Quest Pro and Pico 4. Ultra is experimental |
| Keep the stream for a minute when the headset is taken off | on | Off ends the stream as soon as the headset comes off |
| Picture brightness | 0 | -50 to 50 |
| Picture contrast | 100 % | 50 to 150 |
| Picture gamma | 1.00 | 0.50 to 2.00. Above 1.00 lifts the shadows, which usually suits a dark game better than brightness |
| Picture saturation | 100 % | 0 to 200 |

**VR Debugging**, which you should not need:

| Setting | Default | Notes |
| --- | --- | --- |
| Depth updates per second | 20 | 12 on Quest 2, Quest Pro and Pico 4. Fewer is lighter on the headset, but the depth lags further behind |
| Show depth map | off | Renders the depth map as grayscale instead of the video |
| Swap eyes | off | |
| Save a log file | Warnings and errors | Or off, or verbose. See [Reporting a problem](#reporting-a-problem) |

Elsewhere in the settings:

| Setting | Default | Notes |
| --- | --- | --- |
| Audio: Virtual surround for headsets | off | Places each 5.1 or 7.1 speaker around you in stereo sound, held to the screen as you turn your head. Needs 5.1 or 7.1 chosen above it, and a host and game that output surround |
| Host: Open Desktop automatically | off | A tap on a PC starts its app named Desktop without showing the app list, if the host has one |
| UI: Language | Default | See [Languages](#languages) |
| About: Check for updates | on | Once a day, a notice on the PC list when there is a newer release. See below |
| About | | The version and commit, the GPLv3 licence, and Report a problem |

Check for updates is the one thing this fork adds that reaches anything besides your PC and a report
you choose to send. At most once a day, when the PC list opens, the app asks GitHub's API for this
repository's latest release. The request carries nothing but the app's version, though GitHub sees
the address it comes from as it would for any web page. If that release is newer, a notice above the
PC list offers View, which opens its page in your browser, and Dismiss, which hides it until a newer
one. Nothing is ever downloaded or installed. To turn it off, untick Check for updates under About
at the end of the settings.

The stream defaults also change on a headset, because the stock ones look bad on a virtual screen:

| Setting | Default |
| --- | --- |
| Resolution | 2560x1440 |
| Frame rate | 90, or 72 on Quest 2, Quest Pro and Pico 4 |

1440p is the default because 4K costs decode latency and host bitrate for a gain that is easy to
miss. 4K is there in the list if you want it, and is worth trying. 720p is unusable on a virtual
screen this size and 1080p is merely acceptable. Bitrate follows the resolution and frame rate as
it does upstream in Android, so changing either there resets it. The frame rate list also offers every rate the
headset's display can run, and a 1440p stream at 120 fps has held 120 Hz with the 3D on, on a
Quest 3.

Use **Custom resolution** for sizes such as 3440×1440. Both dimensions must be even, at least
320×180, at most 8192 in either direction and at most 7680×4320 pixels in total. The host
display, encoder and headset decoder must also support the size. Picking a preset restores it.

The shortcut action appears when the launcher reports support for pinning. On headsets that
lack pinning, **Open Desktop automatically** can save a step.

"Show performance stats while streaming" works inside the VR session and adds the display rate,
warp GPU time, the depth model with its inference time, rate, age and skipped maps, and audio
underruns to the usual figures, with the clock and battery on its first line.

## Streaming diagnostics

During an XR stream, open **Cog → Display → Stats → Diagnostics** on any screen.
**Off** and **On** still control the small performance overlay independently.
In motion aim, hold the left Menu button without the left grip for 0.8 seconds.
This works even with controller pointing disabled. From gamepad mode, use your
usual shortcut to return to the pointer first.

Point and release the trigger or pinch on a button. Grip the sheet to move it.
Use **×** to close, release the controls and centre the sticks. While the sheet
is open, XR mouse, keyboard, motion and pad controls stay out of the game.
Motion aim resumes from the new orientation. The game keeps running.

- **FPS** and **Network** show up to 60 one-second samples, newest on the right.
  Use **◀** to freeze the graph and step back, **▶** to step forward and **Live**
  to catch up. Switch between the two graphs to inspect the same instant.
  The numbers beside each graph show the selected sample and the scale at the right
  runs from zero to the marked maximum. Gaps and dashes mean unavailable. A tilde
  marks an estimate.
- **Advice** checks the last five active samples. Compare the decoder output size,
  codec, stream FPS and current bitrate target at the top with the launch settings
  below the numbers. A PC preset and game overrides can both contribute. Try the
  suggested adjustment in the game profile or test the PC with Streaming calibration.
  The checks are rules of thumb. They never change a setting or run a calibration.
  Check with motion on screen, since an idle desktop can send very few frames.
- **History** shows the last eight completed XR sessions for this game on this PC,
  newest first. Arrows select an earlier summary. **Clear all** asks for confirmation
  and leaves the current session running. Removing the PC clears its history. Only
  summaries are saved, in private local storage excluded from Android backups.
  A session needs at least one full interval. A forced process exit can lose it.
- **Copy report** puts a plain-text session summary on the headset clipboard for
  pasting into another app. In History it copies the selected session. Elsewhere
  it covers the current session, even while inspecting a frozen graph. It includes
  settings, averages, peak estimated round-trip time, reconnects and headset holds.
  It omits names, game titles, addresses, identifiers, credentials, input and logs.
  Nothing is uploaded by this action. Review clipboard contents before sharing.

**Reading the numbers.** Received counts distinct video frame numbers reaching
the decoder. Decoded counts codec outputs, including frames dropped by pacing.
Surface counts buffers released for rendering, the stage called rendering in
the lightweight overlay. XR rendered estimates fresh video draws from newly
latched textures. Repeating a layer, drawing both eyes or splitting a desktop
does not multiply this count. The runtime does not tell this panel which video
frames reached the display. Displayed FPS is unavailable. Refresh Hz is separate.

MediaCodec time estimates the delay from enqueue to decoder output. RTT and
variation are control-channel estimates. Video Mbps measures compressed payload.
RTP gaps estimate missing video packets including parity before repair, allowing
64 sequence positions for reordering. Very late packets can look lost. Frame
gaps count skipped frame numbers and can have other causes. These figures do
not measure maximum bandwidth or input-to-display latency.

The graphs cover the single source stream across all desktop regions. Sleep
and reconnection close the sheet and start fresh graphs on return. Active samples
stay in one summary across automatic retries. A lower retry bitrate is temporary.
A fresh launch or recreated activity starts a new session.

## Reporting a problem

Use Report a problem under About at the end of the settings, or on the About tab of the panel
inside a session. Write what happened, and your email if you want a reply, then press Send. The
report carries your note, the version and the commit it was built from, the headset, your settings
and environment, why VR last failed to start if it did, and the newest 6 MB of the two log files.
The log can include your PC's name and its address on your network.

Send posts the report to the collector the build was made with, which works from a headset with no
email app, and nothing is kept on the headset. Only when that fails is the report saved beside the
log in `Download/MoonlightXR`, with both logs whole, and the screen says why and shows the path:
"Could not send", "The collector is busy" when it is at its limits, or "This build has no
collector" for a build made without one (see [Report collector](#report-collector)). Only the
newest five saved reports are kept.

The log itself is `Download/MoonlightXR/moonlight.log`, which the headset's file manager can open
and which can be copied off over USB without adb. "Save a log file" sets how much goes in it, and
a change takes effect when the app restarts. At 5 MB it rolls over into `moonlight.previous.log`,
so the two together never take more than 10 MB. If Download cannot be written to, after a
reinstall for instance, the log goes to the app's own folder and the setting shows where. Look a
log over before attaching it to a public GitHub issue.

## Building

Requires Android Studio with the NDK, and the submodules:

    git submodule update --init --recursive

Debug build:

    ./gradlew assembleNonRootDebug

The APK lands in `app/build/outputs/apk/nonRoot/debug/`. Install it with `adb install -r`.

### Tests

The parts of the renderer with no GL, OpenXR or Android in them, the maths, the depth map
filtering, the rate choice, the input rules, the layout, the room parsers and the surround's
convolution among them, build and run on a desktop with any C compiler, and the Java side has plain
unit tests for the settings, the depth presets, the report, the update check and the virtual
surround:

    make -C app/src/test/cpp test
    ./gradlew testNonRootDebugUnitTest

GitHub builds run only when you choose **Actions → Build → Run workflow**. Select
`master` to run both test suites, check translations with `tools/check_strings.py`,
run lint and build the debug and release APKs. Pushes, tags and pull requests
do not start builds automatically.

A manual run targeting a `v*` tag can publish a signed APK to that tag's GitHub
release. Signing uses the `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` and `KEY_ALIAS`
repository secrets. Unsigned APKs remain workflow artifacts.

### Report collector

With `reportUrl` and `reportToken` set in `keystore.properties` (or `moonlightReportUrl` and
`moonlightReportToken` passed with `-P`), Send posts the report to that https URL as JSON, with the
token as a bearer token. `tools/report-worker` is a Cloudflare Worker that takes exactly that and
emails it on as an attachment; its README has the fields, the limits and the answers. Both values
are baked into the APK, which is why they belong in the ignored file rather than in
`gradle.properties`. A build without them still has Send, which then saves the report on the
headset and says the build has no collector.

### Release APK

A headset will not install an unsigned APK, so the release build has to be signed. Create a
keystore once:

    keytool -genkeypair -v -keystore release.keystore -alias moonlightvr \
        -keyalg RSA -keysize 2048 -validity 10000

Then copy `keystore.properties.example` to `keystore.properties` and fill in the password. Both
that file and the keystore are gitignored. The build picks it up on its own:

    ./gradlew assembleNonRootRelease
    adb install -r app/build/outputs/apk/nonRoot/release/app-nonRoot-release.apk

Without `keystore.properties` the build still works, but it produces
`app-nonRoot-release-unsigned.apk` and you have to align and sign it yourself:

    zipalign -f 4 \
        app/build/outputs/apk/nonRoot/release/app-nonRoot-release-unsigned.apk \
        moonlight-vr-release.apk
    apksigner sign --ks release.keystore moonlight-vr-release.apk
    apksigner verify moonlight-vr-release.apk
    adb install -r moonlight-vr-release.apk

`zipalign` and `apksigner` are in `$ANDROID_HOME/build-tools/<version>/`. The release build installs
as `com.gilleece.moonlightxr` and a debug build as `com.gilleece.moonlightxr.debug`, so the two
install side by side and pair with your host separately. Worth knowing while developing: they are
separate apps with separate settings, so a change tested on one is not on the other.

Debug builds also read the `debug.moonlight.*` system properties, so the warp, pointer and glow
tuning can be changed over `adb shell setprop` mid session, and `setprop debug.moonlight.capture 1`
dumps a frame's warp inputs for `tools/warp_lab.py`. Release builds leave all of that out.

The release APK is about 111 MB. It includes the depth models (EdgePad, both ZipDepth variants
and MiDaS), the three rooms with their textures at
two sizes, the surround's HRTF set and the LiteRT native libraries for four ABIs. Only `arm64-v8a`
is ever loaded on a headset; the other three are kept so the same build still runs on phones.

## Code layout

The XR side lives in two places. On the Java side `XrRenderer.java` owns the threads, the
SurfaceTexture the decoder renders into, the frame loop and what gets saved between sessions;
`XrPanels.java` draws the picker, the settings panel, the keyboard and the prompts and sheets,
since Java is the only place Android will lay out text; `MidasDepthSource.java` runs both depth
models on LiteRT, on the GPU or the CPU as the headset allows; `XrPad.java` decides how gamepad
mode's pad arrives on the host; `utils/BugReport.java` puts a report together for both report
screens; and the virtual surround lives in `binding/audio/`, with its convolution in a small native
library of its own under `app/src/main/jni/xr-audio/`. Everything OpenXR and GL is native, under
`app/src/main/jni/xr-renderer/`, one module per concern:

| File | What it holds |
| --- | --- |
| `xr_shared.h` | Every value Java and the native side agree on; the build generates `XrShared.java` from it |
| `xr_renderer.h` | The native-only constants, the context struct and what each module exports |
| `xr_session.c` | Instance, session, the video swapchain, session state and the JNI lifecycle |
| `xr_display.c`, `xr_rate.c` | The refresh rate and performance levels asked of the runtime, and the rate choice, frame budget and depth rate governor behind them |
| `xr_gl.c` | GL setup, the depth upsample, offset search and warp passes, the GPU timer |
| `xr_depth.c` | The depth model's staging across the frame loop, the stage thread and the depth thread |
| `xr_depthmap.c` | The CPU side of the depth map: its range, the low pass, the averages over time and the scene cut detector |
| `xr_input.c` | Actions and bindings, hands and gaze, and the per frame input pass |
| `xr_gate.c`, `xr_pinch.c` | Whether a controller, a hand or the eyes may point, the pinch and the triple pinch hand lock |
| `xr_headaim.c` | Head turns into mouse motion |
| `xr_motion.c` | Controller rotation, precision, clutch, stick movement and live tuning |
| `xr_gamepad.c`, `xr_pad_profile.c` | Paired controllers, shortcuts, per-game mappings, stick response, gyro and mouse |
| `xr_keys.c` | The keyboard's sheets and its held Shift, Ctrl, Alt and Win |
| `xr_ui.c` | Where the furniture and the panels sit and what the ray is over |
| `xr_layout.c` | The bar's row under the picture, the stand in screen the panels hang from in a room, the hit tests and the panel's tracks |
| `xr_notice.c` | The splash, the panel fades and the toast queue |
| `xr_layers.c` | The composition layers of a frame, in draw order |
| `xr_assets.c` | The art swapchains and the uploads from Java that fill them |
| `xr_ambilight.c`, `xr_glow.c` | The frame colour sample, letterbox detection and the glow, flat or round a curved screen |
| `xr_grade.c` | The picture's brightness, contrast, gamma and saturation |
| `xr_room.c` | The 3D rooms and the table of seats, screens and lighting behind them |
| `xr_roommesh.c`, `xr_atlas.c` | The parsers for a baked room's mesh and its ASTC texture |
| `xr_controller.c`, `xr_model.c` | When the ray and the controller model show, and the model drawn at each grip |
| `xr_math.c` | Vectors, quaternions, the one euro filter and projection |
| `xr_shaders.c` | The GLSL |
| `xr_log.c`, `xr_debug.c` | The file log, the setprop tuning knobs and frame capture |

## Languages

The app is complete in nineteen languages besides English, in the headset and in the settings:
Czech, Danish, Dutch, Finnish, French, German, Italian, Japanese, Korean, Norwegian Bokmål, Polish,
Portuguese (Brazil), Russian, Simplified Chinese, Spanish, Swedish, Traditional Chinese, Turkish
and Ukrainian. Where upstream Moonlight already had a translation its strings are kept. French and
Chinese were started by [@moi952](https://github.com/moi952) and
[@TianQuanDiWen](https://github.com/TianQuanDiWen), and the rest of the VR side was translated in
house, so most of it has not been read by a native speaker yet. Corrections from native speakers
are welcome as pull requests. The language list also offers upstream's other translations, where
the VR parts stay in English.

## Licences

GPLv3, as upstream. Added dependencies are all compatible: the Khronos OpenXR loader (Apache 2.0),
LiteRT and its GPU delegate (Apache 2.0), and the MiDaS v2.1 small depth model (MIT), converted to
TensorFlow Lite by `tools/convert_midas.py` and committed as an asset.

The default depth model is [EdgePad](https://github.com/tB0nE/nightfall/releases/tag/edgepad-models-2026-10-08),
a ZipDepth fine-tune by Ty Hattingh and the Nightfall authors. The public 512×288 weights are
converted to FP16 TensorFlow Lite with `tools/convert_edgepad.py`. The MIT notice covering
Fabio Tosi's original weights and the Nightfall authors' fine-tune and exported graphs ships
in the APK as `assets/licenses/edgepad_LICENSE.txt`.

[ZipDepth](https://github.com/fabiotosi92/ZipDepth) by Fabio Tosi (MIT) is also available,
converted to TensorFlow Lite by `tools/convert_zipdepth.py` (fp16, 512x288) and
`tools/quantize_depth.py` (the int8 copy the XR2 Gen 1 headsets run) and committed as assets. Its
licence ships in the APK as `assets/licenses/zipdepth_LICENSE.txt`. Two ideas in the depth path
came from [Nightfall](https://github.com/tB0nE/nightfall) (GPLv3), another Moonlight client with
realtime 3D: exporting ZipDepth's learned upsampling head for the GPU delegate, and smoothing the
depth map over real time rather than per frame. Both are implemented independently here.

Thanks to [moi952](https://github.com/Gilleece/moonlight-android-xr/pull/30) for raising keyboard
layout support and [dzt000](https://github.com/Gilleece/moonlight-android-xr/pull/31) for the USB
link proposal that informed handling of scoped IPv6 addresses.

Virtual surround uses the KEMAR head related transfer function measurements by Bill Gardner and
Keith Martin, MIT Media Lab, 1994 ("HRTF Measurements of a KEMAR Dummy-Head Microphone", MIT Media
Lab Perceptual Computing Technical Report #280). The data "is provided free with no restrictions on
use, provided the authors are cited when the data is used in any research or commercial
application". The 37 elevation 0 files of the compact set ship unchanged in `assets/hrtf/kemar/`,
with those terms in the `LICENSE.txt` beside them.

The Home Theater, Grand Cinema and Synthwave environments are the fork author's own models,
Copyright (c) 2026 Sean Gilleece / Woodford XR, licensed under
[Creative Commons Attribution 4.0](http://creativecommons.org/licenses/by/4.0/) with attribution to
Sean Gilleece / Woodford XR. They were first made for Depthray, Woodford XR's VR video player, and
are borrowed from it here. Their meshes are baked by `tools/bake_room.py` and their textures
compressed to ASTC by `tools/atlas_astc.py`, which runs ARM's
[astc-encoder](https://github.com/ARM-software/astc-encoder) (Apache 2.0) at build time only; the
commands are in each room's `NOTE.txt` under `tools/rooms/`.

The controller model drawn when "Show the controllers" is on is this repository's own work,
Copyright (c) 2026 Sean Gilleece / Woodford XR, licensed under
[Creative Commons Attribution 4.0](http://creativecommons.org/licenses/by/4.0/) with attribution to
Sean Gilleece / Woodford XR. It is made in code by `tools/make_controller.py` and baked by
`tools/bake_room.py`, as `tools/models/controller/NOTE.txt` describes.

---

# Moonlight Android

[![AppVeyor Build Status](https://ci.appveyor.com/api/projects/status/232a8tadrrn8jv0k/branch/master?svg=true)](https://ci.appveyor.com/project/cgutman/moonlight-android/branch/master)
[![Translation Status](https://hosted.weblate.org/widgets/moonlight/-/moonlight-android/svg-badge.svg)](https://hosted.weblate.org/projects/moonlight/moonlight-android/)

[Moonlight for Android](https://moonlight-stream.org) is an open source client for NVIDIA GameStream and [Sunshine](https://github.com/LizardByte/Sunshine).

Moonlight for Android will allow you to stream your full collection of games from your Windows PC to your Android device,
whether in your own home or over the internet.

Moonlight also has a [PC client](https://github.com/moonlight-stream/moonlight-qt) and [iOS/tvOS client](https://github.com/moonlight-stream/moonlight-ios).

You can follow development on our [Discord server](https://moonlight-stream.org/discord) and help translate Moonlight into your language on [Weblate](https://hosted.weblate.org/projects/moonlight/moonlight-android/).

## Downloads
* [Google Play Store](https://play.google.com/store/apps/details?id=com.limelight)
* [Amazon App Store](https://www.amazon.com/gp/product/B00JK4MFN2)
* [F-Droid](https://f-droid.org/packages/com.limelight)
* [APK](https://github.com/moonlight-stream/moonlight-android/releases)

## Building
* Install Android Studio and the Android NDK
* Run ‘git submodule update --init --recursive’ from within moonlight-android/
* In moonlight-android/, create a file called ‘local.properties’. Add an ‘ndk.dir=’ property to the local.properties file and set it equal to your NDK directory.
* Build the APK using Android Studio or gradle

## Authors

* [Cameron Gutman](https://github.com/cgutman)  
* [Diego Waxemberg](https://github.com/dwaxemberg)  
* [Aaron Neyer](https://github.com/Aaronneyer)  
* [Andrew Hennessy](https://github.com/yetanothername)

Moonlight is the work of students at [Case Western](http://case.edu) and was
started as a project at [MHacks](http://mhacks.org).
