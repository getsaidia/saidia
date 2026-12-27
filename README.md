# Saidia

Saidia is an Android app that uses your phone for you. You say or type what you want, such as
"turn on dark mode" or "set a timer for ten minutes", and it opens apps, taps, types and scrolls
until it's done. You can stop it at any time.

It's in early testing. It makes mistakes, so watch it work, and don't rely on it for anything
important. For now it understands English only.

## How it works

Saidia repeats three steps until the task is finished:

1. **Read the screen.** Android's accessibility service gives Saidia the text and buttons on the
   screen. Saidia turns them into a short numbered list.
2. **Ask the model.** Your request, that list and the last few actions go to an AI model. The model
   picks one action, such as "tap 4" or "scroll down".
3. **Do that one action,** then read the screen again to see what changed.

Simple requests, such as setting a timer, can skip the model.

The app has its own safety rules, which don't depend on the model:

- **It asks before it sends, deletes or posts, and stops at payments.** It asks before it calls
  someone, too. It goes by the words on buttons, so it can miss one.
- **It stops in apps that look like banking or payment apps,** unless you allow the app. It goes by
  the app's name, so it can miss one. You can add any app under Settings > Blocked apps.
- **It stops in password managers it knows,** and, on Android 11 and later, on screens that forbid
  screenshots.

## Choosing a brain

The "brain" is the AI model that picks each action.

| Brain | Where it runs | Good to know |
|---|---|---|
| **On this phone** | Gemma 4, on the phone | Screens aren't sent to a model elsewhere. Slower, and best for simple tasks. Needs a 64-bit ARM phone with 4 GB of memory or more, and a one-time download of about 2.4 GB from Hugging Face. |
| **Saidia Cloud** | Google's Gemini, through Saidia's server | Faster and better at longer tasks. Needs the internet, and has a daily limit. |
| **For developers** | Your own Gemini or Claude key, an Ollama server, or any OpenAI-compatible server | Your key and your terms. |

A build from this source has no Saidia Cloud, because the server and its address aren't included. It
starts on the phone's own model.

## What leaves your phone, and when

**With "On this phone":** your request and your screens stay on the phone while Saidia works. The
apps it uses for you still go online as they normally do.

**With a cloud brain:** at each step that needs the model, Saidia sends:

- your request, the text on the screen, and the last few actions and their results;
- sometimes a picture of the screen, when the text isn't enough or the task is stuck. That's at most
  five in a task, only with Gemini or Saidia Cloud, and you can turn it off.

Before text goes to a cloud brain, Saidia replaces phone numbers, email addresses, web links and long
numbers, such as card numbers, with stand-ins. This is on by default and doesn't catch everything:

- **Names and messages are sent as they are.** You can list names and words to hide.
- **Pictures aren't cleaned.** The model sees the whole picture.

Saidia Cloud passes all this to Google's Gemini, on Google's paid service. Under its terms, Google
doesn't use what's sent to improve its products, and keeps it for a limited time to check for misuse.
With your own key or server, that provider's terms apply. If you use your own server, the
replacing is off unless you turn it on.

**Your voice:** Saidia uses Android's on-device speech recognition where the phone has it. If it
doesn't, Saidia asks before using the phone's usual speech service, which may send audio online.

**Your runs:** Saidia keeps a record of each task on the phone, for up to 30 days. A record can hold
screen text and pictures. It leaves the phone only if you share or send it.

**Your contacts:** Saidia looks up names on the phone and doesn't upload your contact list. A
contact's name can still be sent as part of your request or the text on a screen.

## Permissions, and why

| Permission | Why |
|---|---|
| Accessibility service | To read the screen and to tap, type and scroll. Saidia can't do tasks on the screen without it. |
| Internet, network state | To reach a cloud brain or your server, download the phone's model, and tell you when you're offline. |
| Microphone | To hear you. Also used while a spoken task runs, and for "Hey Felix" if you turn it on. |
| Notifications | To show that Saidia is working, with a Stop button, and to ask you questions. |
| Notification access (optional) | To answer questions about your notifications. |
| Contacts (optional) | To find the person you name. |
| Phone calls, phone state (optional) | To place a call after you say yes, and to ask which SIM to use. |
| Alarms | To set timers and alarms in your clock app. |
| Run in the background, ignore battery saving, start at boot | To keep a task going, and to start again after a restart. |
| Change secure settings | For development phones only. It can be granted only with `adb`, and nothing needs it. |

"Hey Felix" is off by default and still being tested. It needs Android 12 or newer. Say "Hey Felix",
wait for the sound, then say your request. It can miss you, and it can wake by mistake, for example when
a TV or another AI voice is talking.

On Android 16 or newer, Saidia can't read screens that an app marks as sensitive, such as some pages in
Settings.

## Install it

**On many phones, Android blocks installing Saidia straight from a download.** You'd see "App blocked to protect your device". Google's Play Protect does this to downloaded apps like Saidia, because Saidia uses Android's Accessibility service to read your screen and tap for you. It doesn't mean your phone is broken or the file is damaged. Please leave Play Protect on.

For now, you install this preview from a computer, with a USB cable. It takes about 15 minutes. We're working on an easier way.

**You need:** a Windows, Mac or Linux computer, and a USB cable that can transfer files (some only charge).

### 1. Download two things to your computer

- **Saidia:** `saidia-0.1.apk`, about 121 MB, from the [latest release](https://github.com/getsaidia/saidia/releases).
- **Google's Platform Tools,** the small free program that installs the app: https://developer.android.com/tools/releases/platform-tools. Pick your computer's version and unzip it. You get a folder called `platform-tools`.

Move the Saidia file into the `platform-tools` folder.

### 2. Open a command window in that folder

- **Windows:** open the `platform-tools` folder, click the address bar at the top, type `powershell` and press Enter.
- **Mac:** open **Terminal**, type `cd` and a space, drag the `platform-tools` folder onto the window, and press Enter.
- **Linux:** right-click inside the folder and choose **Open in Terminal**.

### 3. Check the Saidia file

Type the line for your computer and press Enter:

| Computer | Type this |
|---|---|
| Windows | `Get-FileHash saidia-0.1.apk` |
| Mac | `shasum -a 256 saidia-0.1.apk` |
| Linux | `sha256sum saidia-0.1.apk` |

The long code it shows should match the SHA-256 on the release page (capital or small letters don't matter).

If it doesn't match, delete the file and download it again. Don't install it.

### 4. Get your phone ready

1. Open **Settings > About phone** and find **Build number**. On Samsung it's under **Software information**. On Xiaomi and Redmi, use **OS version** or **MIUI version** instead.
2. Tap it **7 times**, until your phone says you're a developer.
3. Find **Developer options** in Settings. It's often under **System**, or **Additional settings** on Xiaomi and Redmi.
4. Turn on **USB debugging**. On Xiaomi and Redmi, also turn on **Install via USB**. Your phone may ask you to sign in to a Xiaomi account for that.
5. Connect the phone to the computer with the cable. Your phone asks whether to allow USB debugging. Tap **Allow**.

### 5. Install Saidia

Type this and press Enter. On Windows, start with `.\adb` instead of `./adb`.

```
./adb devices
```

You should see one line that ends in `device`. If it says `unauthorized`, unlock your phone and tap **Allow**. If the list is empty, try another cable or USB port.

Then type:

```
./adb install saidia-0.1.apk
```

If your phone asks whether to install it, tap **Install**. When the computer says `Success`, unplug the phone.

If your phone or a setting such as Samsung's Auto Blocker stops the install, please wait for the easier way instead of turning your phone's protection off.

### 6. Open Saidia

Follow the steps in the app. On Android 13 or newer, your phone may first refuse to turn on Accessibility. It says "Restricted setting" or "App was denied access". Close that message, then:

1. Open **Settings > Apps > Saidia**.
2. Tap **⋮** at the top right, then **Allow restricted settings**.
3. Go back and turn Saidia on.

### 7. Turn USB debugging off again

You don't need it to use Saidia. Turning it off in **Developer options** is safer.

## Build it

You need JDK 21 and the Android SDK with platform 35 (JDK 17 may work, but we haven't tried it). The
first build downloads its libraries, so it needs the internet. Saidia runs on Android 8.0 or newer.

```sh
export ANDROID_HOME=/path/to/Android/Sdk
./gradlew :app:testDebugUnitTest    # the tests
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

The debug app is about 200 MB, because it holds the AI libraries for several kinds of processor.

Install it with `adb install -r app/build/outputs/apk/debug/app-debug.apk`, then follow the steps
in the app.

These optional settings go in `~/.gradle/gradle.properties`, never in this repository:

- `valet.relayUrl`: the address of a server that offers the same service as Saidia Cloud.
- `valet.googleClientId`: a Google web client ID, for signing in to that server.
- `valet.releaseSigning`: the path of a file with your own signing details, for a signed release build.

The app used to be called Valet, so you'll still see that name in the code.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md).

## Licence

Saidia, an Android app that uses your phone for you.
Copyright © 2026 Opegbemi Matthias Busoye

This program is free software: you can redistribute it and/or modify it under the terms of the GNU
Affero General Public License as published by the Free Software Foundation, either version 3 of the
License, or (at your option) any later version.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even
the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Affero General
Public License for more details.

You should have received a copy of the GNU Affero General Public License along with this program, in
[LICENSE](LICENSE). If not, see <https://www.gnu.org/licenses/>.

In short, you may use, change and share it. If you share a changed version, or let people use one over
a network, you must offer them its source under the same licence. The licence is what counts, not this
summary.

### Google's sign-in libraries

Signing in to Saidia Cloud uses Google's libraries, which aren't open source.

> **Additional permission under section 7 of the GNU Affero General Public License, version 3**
>
> If you modify this program, or any covered work, by linking or combining it with Google Play services'
> client libraries or Google's sign-in libraries (`com.google.android.gms` and
> `com.google.android.libraries.identity.googleid`, or modified versions of them), containing parts
> covered by the terms of the Android Software Development Kit License or the Google APIs Terms of
> Service, the licensors of this program grant you additional permission to convey the resulting work.

The wording of this permission is pending review by a licensing expert.

F-Droid needs a build without Google's libraries. There isn't one yet.

### Not part of this licence

- **The name "Saidia", its logo and the character pictures** (`valet_*.webp`, made with Google's
  Gemini). They're Saidia's brand:
  - **Unchanged copies** built from this source may include them, and you may share those copies.
  - **Changed versions** that you share must use their own name, logo and pictures instead.

  These don't count as changes:
  - using the settings the app offers, such as another model, your own Gemini or Claude key, or your own
    or your office's server;
  - signing the app with your own key;
  - a translation that Saidia has accepted.

  A copy that you share already set to a different server does count as changed, so it needs its own
  name, logo and pictures. That includes a copy built with its own `valet.relayUrl` (see
  [Build it](#build-it)).

  A translated copy that you share also counts as changed until Saidia has accepted the translation.

  A public working copy of this repository (a fork) may keep the brand if it's only there to send
  changes back to Saidia, and isn't shared as an app.

  This condition covers only the brand. All the code stays under the AGPL, changed or not.
  The wording of this rule is pending review by a licensing expert.
- **The "Hey Felix" model files** (`app/src/main/assets/wake/*.onnx`). They have their own licences:
  Saidia's classifier is under CC BY-SA 4.0, and the two openWakeWord models are under Apache 2.0. The
  credits are in [NOTICE.md](NOTICE.md). This is pending review by a licensing expert.
- **Saidia Cloud.** The server's code isn't in this repository, and the licence gives no right to use
  the running service.
- **Other people's work,** such as libraries and AI models. Each has its own licence.
