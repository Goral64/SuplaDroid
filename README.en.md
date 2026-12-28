# SuplaDroid

[Wersja polska](README.md)

A private SUPLA server (Cloud, supla-server and database) on an old Android phone. No root, no Docker, no
Raspberry Pi to buy. The phone is lying in a drawer anyway.

**This is a test version.** There are two ways: a normal app installed from an APK file (new, no
commands at all), or the Termux version I started with. I want to see how it behaves on different phones,
so I am looking for testers.

## The app (APK)

1. On the phone, download [SuplaDroid-0.5.0.apk](https://github.com/Goral64/SuplaDroid/releases/download/v0.5.0/SuplaDroid-0.5.0.apk).
2. Open the downloaded file. Android asks whether the browser may install apps. Allow it and go back to
   the installation. If Play Protect warns you, choose "Install anyway". A message that the app is not
   compatible with the phone means an Android older than 7: SuplaDroid will not run on that phone. Nor will
   it work on a 32-bit Android (common on TVs) or on a PC (Windows, emulators), although the app itself
   installs there: the server programs are for 64-bit ARM only.
3. Start SuplaDroid. The first screen shows whether the phone is up to it (Android, RAM and free space). Then you
   enter the e-mail and password for the account, allow background work, and the app sets up the server.
   That takes 1-3 minutes.
4. At the end you see the phone and Cloud address, e.g. `http://192.168.1.50:8080`. Open it in a browser
   on your computer and log in.

The server starts by itself after a phone restart. The app tells you about a new version and downloads
it with one button; the data stays. "Open" next to the Cloud address opens it in the phone's browser, and the "More" menu has a new password for the account, the backup, the charger in a socket, the log (also all server logs in one file to send, and a problem report), the reports and a manual update check. Uninstalling the app removes everything, the database included.

The Cloud also shows a device called "SuplaDroid (host)", which is the phone itself: battery level,
charging, battery temperature and free space. When less than 1 GB (or 5% of the storage) is left, the app
shows a notification, because without space the database stops saving.

The phone runs on the charger day and night, and a battery kept at 100% all the time wears out and swells
sooner. If the charger is in a SUPLA socket connected to this server, choose it in "More" → "Charger in a
SUPLA socket". SuplaDroid turns the socket off at 80% battery and on at 40%. It only ever turns it off for
an hour, renewed every 20 minutes until the battery runs down, and the socket counts that time itself. When
you stop the server, the charger comes back on at once. If the phone or the server dies, the socket turns
the charger back on within the hour, even after a power cut in between. A phone sometimes does not take up charging when the charger gets power with the cable already in. If the battery has not risen half an hour after the socket goes on, SuplaDroid turns it off for 10 seconds, at most three times, and then shows a notification. In
the socket's settings, set the state after power-up to on. Tested on a Zamel SGW-01; sockets with
GUI-Generic and SuplaDeviceGUI should work the same way.

The "More" menu has a "Make a backup" button: the database, passwords and settings in one file that you save
wherever you like (Downloads, Google Drive). On a new phone, or after installing again, choose "Restore
from a backup" in the account step and everything comes back: the account, devices, schedules. Devices
reconnect by themselves if the new phone has the same IP address. Keep the backup safe, it holds the
passwords.

On a running server, "Restore from a file" in the "More" menu loads a backup. It replaces everything on
the server. Before that the app saves the current state by itself and goes back to it if the restore fails.

The server can also be managed from a browser on the computer. Turn on "Panel in a browser" in the "More"
menu and open the address shown, e.g. `http://192.168.1.50:8081`. Sign in with the same account as for the
Cloud. The panel shows the phone's name, the services, the battery, the free space and how much memory and CPU SuplaDroid takes, downloads a backup to the computer, uploads a backup
from the computer to the phone (you then restore it in the app, with the button in the box on the status
screen), shows the logs (SuplaDroid, the SUPLA server, the Cloud, the database and more), downloads them without
e-mail addresses, e.g. for the forum, and restarts the services. The panel is off by default. Turn it on only on the home
network, because the phone opens the port in every Wi-Fi it joins. After 5 wrong passwords the panel blocks
the address for a quarter of an hour.

The same way you can bring over the SUPLA Cloud from a [SuplaOS](https://github.com/Goral64/SuplaOS) full
backup made without a password. This is also a way to move an account from the public SUPLA Cloud:
SuplaOS takes it over with its history, and you load its backup on the phone. Before making the backup the
devices have to connect to SuplaOS, and the move has to be finished there. SUPLA Scripts does not come along.

Moving from Termux to the app:

1. In Termux, update SuplaDroid (the install command below) and type `suplad backup`.
2. Stop the server in Termux: `suplad stop`, and if you use Termux:Boot, also
   `rm ~/.termux/boot/supladroid`. Both use the same ports, so they cannot run at the same time.
3. Install the app and choose "Restore from a backup" in the account step. The file picker has a Termux
   entry with the `supladroid-….tar.gz` file in it.

Once everything works, Termux can be uninstalled.

Tested on Galaxy A5 2017 (Android 8), Galaxy A50 (Android 11) and Galaxy A54 (Android 17).

The rest of this page is about the Termux version. The parts about devices, the SUPLA app and the
limitations apply to both.

## What is inside

- SUPLA Cloud (the official release from SUPLA's GitHub; the app has it inside, the Termux version
  downloads it during setup),
- supla-server and supla-scheduler from [supla-core](https://github.com/SUPLA/supla-core), compiled for
  Android, with a few small fixes (in [`packages/supla-core`](packages/supla-core); one adds the "turn off
  for a while" command for switches, needed for the charger control),
- MariaDB 11.8, PHP and nginx from the Termux repository (built the same way for the app).

It works like an installation from [supla-docker](https://github.com/SUPLA/supla-docker): you log in to the
Cloud in a browser, add devices, and enter your server address in the SUPLA app.

## Requirements

The app checks the phone by itself on its first screen. For the Termux version:

- Android 7 or newer, the **64-bit** version (arm64-v8a). A 64-bit CPU alone is not enough: many cheaper
  phones run a 32-bit Android on it, and SuplaDroid will not work there.
- At least 2 GB RAM. The server itself uses about 300 MB.
- About 2 GB of free storage (Termux with the server takes about 1.6 GB).
- Wi-Fi in the same network as your SUPLA devices. A fixed IP address for the phone (set in the router)
  helps a lot.
- A charger. The phone runs all the time.

The easiest way to check a phone is a script. Install Termux (step 1 below) and paste:

```
curl -fsSL https://github.com/Goral64/SuplaDroid/releases/latest/download/check.sh | bash
```

The script installs and changes nothing. It checks Android, RAM, storage and Wi-Fi and tells you whether
the phone will do. It also warns about things I have not tested yet: Android 12 and newer can kill
background processes, and Xiaomi, Huawei and a few other brands put apps to sleep especially eagerly.
If the arm64-v8a Termux does not install at all, the phone has a 32-bit Android and is out.

Tested on a Galaxy A5 2017 (Android 8, 3 GB RAM) and a Galaxy A50 (Android 11, 4 GB RAM).

## Installation

1. Install **Termux** from GitHub. The Play Store version will not work. If you have it, uninstall it
   first.
   - On the phone open [github.com/termux/termux-app/releases](https://github.com/termux/termux-app/releases)
     in a browser.
   - At the newest version expand "Assets" and download the file ending with `arm64-v8a.apk`, e.g.
     `termux-app_v0.118.3+github-debug_arm64-v8a.apk`.
   - Open the downloaded file. Android asks whether the browser may install apps. Allow it and go back to
     the installation. If Play Protect warns you, choose "Install anyway".
   - Start Termux and wait until it finishes setting up (you see a `$` prompt).

   Termux is also on [F-Droid](https://f-droid.org/packages/com.termux/) if you prefer that.
2. In Android settings turn off battery optimization for Termux (Apps → Termux → Battery → unrestricted).
   Otherwise the phone will put the server to sleep.
3. Open Termux and paste:

   ```
   curl -fsSL https://github.com/Goral64/SuplaDroid/releases/latest/download/install.sh | bash
   ```

   The installer downloads the packages, asks for the e-mail and password of your SUPLA account and starts
   everything. It takes 5–10 minutes, depending on the phone and the connection.
4. At the end you get the Cloud address, e.g. `http://192.168.1.50:8080`. Open it in a browser on your
   computer and log in.

If Termux already has your own MariaDB databases, the installer stops and changes nothing. SuplaDroid needs
MariaDB 11.8, because the Cloud database migrations fail on the MariaDB 13 from Termux.

## Devices and the app

- In the device (e.g. GUI-Generic) set the phone's IP address as the server and your account e-mail. The
  server uses a self-signed certificate, so if the device checks the server certificate, turn that off.
- Registration of new devices is enabled for 7 days after the account is created. After that you enable
  it in the Cloud as usual.
- In the SUPLA app: account settings → advanced → server address = the phone's IP address.

## Control

In Termux:

```
suplad status      # what is running
suplad info        # addresses and account
suplad stop        # stop
suplad start       # start
suplad logs        # last supla-server log lines
suplad logs stats  # hourly measurements (CPU, memory, services, battery)
suplad logs pack   # all logs in one file, without e-mail addresses
suplad issue "description" [nick]   # a problem report with the logs, answered with a code for the forum
suplad backup      # database and settings to one file
suplad restore F   # set up from a backup (SuplaDroid, or SuplaOS without a password)
suplad password    # a new password for the account, when you forget the old one
suplad charger N   # charger in the socket with channel ID N (suplad charger list, off to stop)
suplad panel on    # the panel in a browser on port 8081 (off to turn it off)
suplad boot        # start after phone restart (needs the Termux:Boot app)
suplad uninstall   # delete database and settings
```

Termux has to stay running (you see "Termux" in the notifications). A small supervisor restarts anything
that dies within a minute. When the phone gets a different IP address, SuplaDroid updates its settings, but
devices and the app have to be changed by hand, so a fixed address is better.

## Starting after a phone restart

1. Install the **Termux:Boot** app from [GitHub](https://github.com/termux/termux-boot/releases) (the
   `termux-boot-app_..._github.debug.apk` file), the same way as Termux. It has to come from the same place
   as Termux: both from GitHub or both from F-Droid.
2. Open Termux:Boot once.
3. Turn off battery optimization for Termux:Boot too (Apps → Termux:Boot → Battery → unrestricted).
   Without it newer Androids hold it back after a restart and the server does not start.
4. In Termux run `suplad boot`.

After a restart the server comes up by itself within 2–4 minutes, and "Termux" shows up in the
notifications.

## Reports

The app can send a short anonymous report once a day. It is off by default: you tick it in the setup
wizard or later in the "More" menu, and the "Show what is sent" button shows exactly the text that will
go out. The reports help me see which phones SuplaDroid runs on and where it trips up.

A report holds: a random number for the installation (to tell phones apart, not people), the app and Cloud
versions, the phone maker and model, the Android version, RAM, free space, whether background work is
allowed, which services run, for how many hours and what started the server (e.g. the button, a phone restart
or Android itself after closing the app), and the number of devices, channels and client apps.
When setting up fails, it adds the stage and the last lines of the log, with IP addresses and e-mails cut
out. After an update the app sends one more report: from which version, and whether the server came up by
itself and after how many minutes.

It never holds the e-mail, passwords, IP addresses, device names or their identifiers. Reports go to my
server (`supladroid.goral64.pl`); the receiver does not store the senders' addresses and deletes reports
older than a year. Its code is in [`server/reports`](server/reports).

## Reporting a problem

When something does not work, the app (the "More" menu, the "Log" section) and the panel have "Report a
problem". You describe what happens, add your forum nick if you like, and the description goes to me with
all the server logs. You get a code like `SDR-4F2K` to post in the [thread on the SUPLA forum](https://forum.supla.org/viewtopic.php?t=19243),
where I answer. In Termux the same is `suplad issue "description" [nick]`.

A report goes only when you send it with the button. The e-mail addresses are cut out of the logs; device
names and identifiers and home network addresses stay, as without them it is hard to find anything.
Problem reports are kept on my server (`supladroid-issues.goral64.pl`, the same receiver as the anonymous reports) and deleted after 90 days. If you want one
gone sooner, write on the forum with its code.

## Limitations

- The Cloud uses plain HTTP and is meant for the local network only. Do not expose it to the internet.
- Backups are made by hand, there are no automatic ones yet.
- No MQTT, e-mail notifications or Google/Alexa integrations (they need SUPLA services and outside access).
- For now this is for people who like to tinker. Do not rely on it for important things at home.

## Testing and feedback

Most useful for me:

- phone model, Android version, RAM,
- whether the installation worked, and if not, where it stopped (output of `suplad logs` and
  `suplad status`),
- whether the server still runs after a few days, whether Android kills it, temperature and battery
  (output of `suplad logs stats`).

Please use [Issues](https://github.com/Goral64/SuplaDroid/issues) or the [thread on the SUPLA forum](https://forum.supla.org/viewtopic.php?t=19243).

## Building the packages

The `.deb` packages are built in Docker with the [termux-packages](https://github.com/termux/termux-packages)
tools:

```
scripts/build-packages.sh
```

The recipes are in `packages/`: MariaDB 11.8, libpqxx, supla-core (with a few small Android patches) and the
`supladroid` package with the `suplad` script. The MariaDB recipe is the one from termux-packages, moved
back to version 11.8.

## Support

If you find this project useful, you can [buy me a coffee](https://buycoffee.to/goral64).

## License

GPL-3.0, see [LICENSE](LICENSE). SUPLA Cloud and supla-core have their own licenses (GPL-2.0 or later).
SuplaDroid is not a project of the SUPLA company (AC SOFTWARE).
