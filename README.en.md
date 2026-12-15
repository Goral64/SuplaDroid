# SuplaDroid

[Wersja polska](README.md)

A private SUPLA server (Cloud, supla-server and database) on an old Android phone. No root, no Docker, no
Raspberry Pi to buy. The phone is lying in a drawer anyway.

**This is a test version.** It runs in Termux and needs a few commands pasted. The goal is a normal app
installed from an APK file, but first I want to see how it behaves on different phones, so I am looking
for testers.

## What is inside

- SUPLA Cloud (the official release, downloaded from SUPLA's GitHub during setup),
- supla-server and supla-scheduler from [supla-core](https://github.com/SUPLA/supla-core), compiled for
  Android,
- MariaDB 11.8, PHP and nginx from the Termux repository.

It works like an installation from [supla-docker](https://github.com/SUPLA/supla-docker): you log in to the
Cloud in a browser, add devices, and enter your server address in the SUPLA app.

## Requirements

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

## Limitations

- The Cloud uses plain HTTP and is meant for the local network only. Do not expose it to the internet.
- No backups and no one-command updates yet.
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

## License

GPL-3.0, see [LICENSE](LICENSE). SUPLA Cloud and supla-core have their own licenses (GPL-2.0 or later).
SuplaDroid is not a project of the SUPLA company (AC SOFTWARE).
