# MIB2 High emulator

Runs the original MMI software of an Audi with MIB2 High in a window on your PC. You turn the knob, press the keys and
walk through the real menus, without the car.

![The emulator window with the main menu of the original MMI](docs/emulator.png)

**This project contains no software or other files from Audi.** You bring the firmware update for your own MMI.
The emulator unpacks it on your PC and starts it from there.

This is an unofficial hobby project. It is not made, checked or approved by AUDI AG or its suppliers.

## The idea: test here first, then the car

Whatever we want to change on the MMI runs in the emulator first. If it works here, it can go into the car, without the constant worry of bricking the MMI.

We redesigned the MMI of our own 2016 Audi A6 this way:

![Left the original MMI, right our redesign: main menu, drive select and radio](docs/redesign.png)

**Both screenshots on this page are from the emulator, not from a car.** Everything was done in the emulator before we installed it in the car: we drew the new pages, built them, pressed through
all menus and fixed the mistakes. Only then did it go into the car, where it runs today. All values in the screenshots are made up. The redesign itself is not part of this project.

A mistake costs a restart here. In the car, the same mistake can leave you with an MMI that no longer starts. Testing first makes that much less likely, but **it cannot rule it out**. The
emulator does not show:

- whether the installation itself goes well, for example if the power fails in the middle of it
- how a change behaves on the car's own Java engine, which has only 28 MB of memory
- what your car really sends, and how it looks on the real screen: our clock was hidden behind the frame at first

So have a way back to the original software before you install anything. What you install in your car is at your own risk.

### What else it is good for

- **Look through all menus** without sitting in the car.
- **See what other equipment changes:** the simulated car is a text file. Add or remove equipment there, and the car menus change with it.
- **Take pictures of pages**, for a guide or a question in a forum.

## What you need

- Windows 10 or 11
- A **JDK, version 21, 22 or 23**, for example [Temurin 21 (LTS)](https://adoptium.net). Version 24 and newer do not work: they no longer have
  the protection that keeps the car's software away from your files.
- **Python 3.8 or newer** from [python.org](https://www.python.org/downloads/windows/). Tick *Add python.exe to PATH* while installing.
  No extra packages are needed.
- The **firmware update for your MMI**, unpacked: a folder with `metainfo2.txt` and `MMX2` in it. If yours is a `.7z` or `.zip` file, unpack it first.
- About 1.5 GB of free space

This project does not offer firmware and does not link to any. Please do not ask for it here.

## Start

1. Download this project (**Code > Download ZIP**), unpack it, and put the folder on your own disk, for example as `C:\mib2-high-emulator`.
   Do not put it in a OneDrive folder (on many PCs *Documents* is one): Windows would copy the unpacked firmware to the cloud.
2. Double-click **`Emulator.bat`**. Windows may ask whether you trust a file from the internet.
3. Click **Choose folder...** and choose the folder of your firmware update.

The first start takes about a minute. The emulator checks the update for damage, unpacks it and converts the interface program. Later
starts take about 10 seconds. The button **Firmware...** at the bottom right starts another firmware.

## Keys

| In the car | In the window | On the keyboard |
|---|---|---|
| Turn the knob | Mouse wheel, or the arrows beside the knob | Right or Up, Left or Down |
| Press the knob | Click the knob | Enter |
| BACK | BACK | Backspace or Esc |
| MENU | MENU | M |
| The four keys around the knob | Click the four corners of the picture | 1 top left, 2 top right, 3 bottom left, 4 bottom right |
| RADIO, MEDIA, TEL, NAV, CAR, TONE | The buttons | |

Hold a key for one second for a long press. While a screen changes, the MMI ignores keys for a moment; in the car menus,
where the page turns in the 3D picture, for about a second.

## What is real and what is not

```mermaid
flowchart LR
    A[Your firmware update] -->|unpack| B[Files of the unit]
    B -->|convert| C[Audi's menus]
    B --> G[Audi's 3D program]
    C <--> G
    E[Simulated car] --> C
    C --> F[Our graphics]
    G --> F
    F --> D[Emulator window]
```

| Real, from your firmware | Replaced by this project |
|---|---|
| Start-up, menus, screens, texts, fonts, pictures, settings | The graphics library of the menus: `src/hgpc/Hwg.java` |
| The 3D pictures: main menu, drive select, the car in the car menus, turning pages | The processor and the graphics chip they need: `src/emu/arm`, `src/emu/gles` |
| | The car and the other programs of the unit: `src/emu/CarSim.java`, with the answers in `car/a6-2016.car` |
| | The Java engine: your PC's Java runs instead of the car's |

The 3D pictures are drawn by the unit's own 3D program. It is made for an ARM processor, so the emulator translates it while it runs. The first time a 3D page opens it may
stutter for a moment. On a slow PC, switch them off with `-Demu.3d=false` (see *For developers* for how to start with an option).

There is no map, no sound, no phone and no disc, so those pages open but stay empty. All car data is made up.

### Tested with

One firmware only: **MHI2_US_AU57x_K3341** (MU1426, North America, Audi A6/A7 C7 facelift), on Windows 11 with Temurin 21 and Python 3.11.
All menus of this firmware were walked through with the keys, except a few entries that delete things. Other versions of MIB2 High may work, may look wrong or may not start. If you try one, please
[tell us](../../issues) the release name and what happened.

MIB2 Standard, MIB1 (MMI 3G) and MIB3 are different systems and will not work.

## When something goes wrong

| What you see | What helps |
|---|---|
| "needs a JDK of version 21, 22 or 23" | Install Temurin 21 and choose the JDK, not the JRE. Newer versions may stay installed beside it. |
| "Python 3 was not found" | Install Python again with *Add python.exe to PATH* ticked. |
| "There is no firmware update for MIB2 High" | Choose the folder that has `metainfo2.txt` and `MMX2` directly in it. |
| "... is damaged" or "... is not complete" | The update was not copied or unpacked completely. Do that again. |
| "The MMI is waiting for ..." | The simulated car does not answer something this firmware asks for. Details are in `logs/emulator.log`. |
| Anything else | Look into `logs/emulator.log`. |

To begin again from nothing, close the emulator and delete the folders `firmware`, `units` and `out` and the file `firmware.txt`.

## Safety

- Nothing here connects to a car or changes one. The emulator does not make anything that could be installed in a car.
- Your firmware update is only read. The car's software runs on a copy (`units`) that is put back to its original state at every start.
- The car's software cannot write outside that copy, use the network or start programs. This protects against mistakes. It is not meant for running software you
  do not trust.

## Try a change of your own

Work on a copy, never on your only one:

1. Copy the folder `firmware/RELEASE/unit`, for example to `mine`.
2. Change something in the copy:
   - **A picture:** replace one in `mnt/app/eso/hmi/lsd/images` with another of the same name and size.
   - **The program:** put a jar with your Java classes into `mnt/app/eso/hmi/lsd/jars`, for example `mine.jar`. In `mnt/app/eso/hmi/lsd/lsd.sh`, add this line directly above the one that ends in
     `$LSD_DIR/lsd.jxe"`:

         BOOTCLASSPATH="$BOOTCLASSPATH:/eso/hmi/lsd/jars/mine.jar"

     A class with the same name as one of Audi's takes its place.
3. Start the copy from a terminal in the folder of the emulator: `java @emu.args -Demu.firmware=mine emu.EmuWindow`
4. Press through the menus and watch the lines at the bottom of the window. The unchanged MMI already reports about a dozen faults. More than that, or a red line, probably comes from your change; the details are in
   `logs/emulator.log`.

The car's Java is from the time of Java 1.4. If your code uses a class it does not have, the emulator reports that as a fault, as the car would fail on it. `StringBuilder` is one of them, and Java uses it
by itself when you join texts with `+`. **The emulator does not check how new your class files are:** it also runs files that the car cannot read. Those of our redesign have version 46.

This project does not install anything in a car.

## For developers

- **The simulated car** is a text file, `car/a6-2016.car`. Its first lines explain the format. To use another one, start with
  `java @emu.args -Demu.car=car/mine.car emu.EmuWindow`.
- **Pictures without a window:** `java @emu.args -Djava.awt.headless=true emu.Shoot UNITFOLDER test pictures =start MENU ~1500 =menu` starts the MMI, presses MENU and
  saves two pictures; add `-Demu.3d=true` for the 3D pictures. The other steps are described in `src/emu/Shoot.java`. UNITFOLDER is `firmware/RELEASE/unit`.
- **Only unpack:** `java -cp bin emu.Unpack UPDATEFOLDER firmware`
- **Tests:** `bash test.sh` in Git Bash, after a firmware was chosen once in the window. `bash test.sh unpack arm drawing` needs no firmware.
- **The car's own log:** `-Demu.log=all=2,Fw.Domain=6`

| File | What it does |
|---|---|
| `src/emu/EmuWindow.java`, `Console.java` | The window |
| `src/emu/Unpack.java`, `Qnx6.java`, `BootImage.java`, `Lzo.java` | Unpack the firmware update |
| `convert.py`, `j9img.py` | Turn the interface program into normal Java classes |
| `src/emu/Starter.java`, `LsdScript.java` | Start the MMI the way the unit's own start script does |
| `src/emu/CarSim.java`, `Keys.java` | The simulated car and its keys |
| `src/emu/UnitLoader.java`, `Guard.java`, `Fence.java` | Keep the car's software inside its copy |
| `src/hgpc/Hwg.java` | Draw the menus |
| `src/emu/Engine3D.java` | Run the unit's 3D program and show its pictures |
| `src/emu/arm` | An ARM processor: `Arm.java` interprets, `Translator.java` turns the code into Java, `Libc.java` has the system functions |
| `src/emu/gles` | The part of OpenGL ES 2 that the 3D program uses: `Glsl.java` translates shaders, `Gles.java` draws |

Help is welcome. Please never add or attach firmware or files taken from it. `.gitignore` allows only the files of this project, so that
this cannot happen by mistake.

## Licence

[PolyForm Noncommercial 1.0.0](LICENSE). In short, and the licence itself counts:

- **Free for private and other non-commercial use.** You may use it, change it and share it, also changed. Pass the licence and its first line on with it.
- **No commercial use without permission.** That means for example selling it, offering it as part of a paid service, or using it to develop something you sell. If you want to do that, ask in an
  [issue](../../issues) first.

The licence covers the files of this project, not the firmware you use with it, and not Audi's menus, symbols and car that can be seen in the screenshots. Audi and MMI are trademarks of AUDI AG; they are
used here only to say what the emulator works with.
