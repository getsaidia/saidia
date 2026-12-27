# Saidia

**AI for the phone you already have.** Saidia is a free, open-source Android app that uses your phone
for you. Say or type what you want, such as "turn on dark mode" or "set a timer for ten minutes", and
it opens apps, taps, types and scrolls until it's done. You can stop it at any time.

[Install it](#install-it) · [Website](https://saidia.app) · [Ask a question](https://github.com/getsaidia/saidia/discussions) · [Help build it](CONTRIBUTING.md)

## See it work

**"Search YouTube for piano music."** A real recording on a Samsung Galaxy A10s: one take, with sound. An
account icon is covered.

https://github.com/user-attachments/assets/a1e18046-d7e2-4e22-bef2-70dfca8903e9

**"Tell Mum good evening on WhatsApp."** A real recording on a Redmi Pad 2 Pro 5G: one take, with sound and
private details hidden. Saidia asks before it sends.

https://github.com/user-attachments/assets/07c990d6-594b-428e-b03a-af3818b99be6

> **Known problem in 0.1:** if you tap Stop before a WhatsApp message goes out, Saidia stops and doesn't
> send it, but it can still say "Sent". Check the chat to be sure.

## Before you try it

Most assistants need a new phone or a new gadget. Saidia is for the Android phone you already have: it
works the apps that are on it, the way you would.

- **It's an early preview.** It makes mistakes, so watch it work, and don't rely on it for anything
  important.
- **You need** Android 8.0 or newer, and you must be 18 or older. For now Saidia understands English
  only, and it installs from a computer with a USB cable.
- **We've tested it on** a Redmi Pad 2 Pro 5G tablet (Android 16), a Redmi phone (Android 13) and a
  Samsung Galaxy A10s (Android 11). Other Android phones may work, but we haven't checked them.
  [Tell us how it goes on yours](https://github.com/getsaidia/saidia/issues/2).
- **What it sends and keeps** is explained [below](#what-leaves-your-phone-and-when) and in the
  [privacy policy](https://saidia.app/privacy).
- **The name:** "Saidia" means "help" in Swahili. The voice you call is "Felix", a name that's easy
  to say.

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
| **Saidia Cloud** | Google's Gemini, through Saidia's server | Faster and better at longer tasks. Needs the internet. During the preview each install gets 20 requests a day, and one task uses several. |
| **For developers** | Your own Gemini or Claude key, an Ollama server, or any OpenAI-compatible server | Your key and your terms. |

The daily count starts again at midnight UTC. Everyone also shares a total for the day, so on a busy
day Saidia Cloud can run out sooner.

**There's no sign-in in the released app today.** Saidia Cloud counts requests by a random code the app
makes when it's installed. The code has an option for signing in with Google, which someone building
their own copy can turn on (`valet.googleClientId`, under [Build it](#build-it)). The released app
doesn't use it yet.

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
| Microphone | To hear your spoken request, and your spoken answers while a task runs. If you turn "Hey Felix" on, also to listen for that name while the screen is on. |
| Notifications | To show that Saidia is working, with a Stop button, and to ask you questions. |
| Notification access (optional) | To answer questions about your notifications. |
| Contacts (optional) | To find the person you name. |
| Phone calls, phone state (optional) | To place a call after you say yes, and to ask which SIM to use. |
| Alarms | To set timers and alarms in your clock app. |
| Run in the background, ignore battery saving | To keep a task going while another app is on screen, and to stop the phone closing Saidia in the middle of one. |
| Start at boot | On a normal install, nothing of Saidia's starts from this. After a restart, Android itself turns Saidia's accessibility service back on, and "Hey Felix" listens again if you had it on. The permission only serves the development feature in the next row. |
| Change secure settings | For development phones only. Some phones switch Saidia's accessibility service off when they close the app. With this permission, Saidia can switch it back on. Android never gives it on a normal install: only a developer can grant it, from a computer with `adb`. Without it, nothing happens. |

"Hey Felix" is off by default and still being tested. It needs Android 12 or newer. Say "Hey Felix",
wait for the sound, then say your request. It can miss you, and it can wake by mistake, for example when
a TV or another AI voice is talking.

On Android 16 or newer, Saidia can't read screens that an app marks as sensitive, such as some pages in
Settings.

## Install it

**On many phones, Android blocks installing Saidia straight from a download.** You'd see "App blocked to
protect your device". Google's Play Protect does this to downloaded apps like Saidia, because Saidia
uses Android's Accessibility service to read your screen and tap for you. It doesn't mean your phone is
broken or the file is damaged. Please leave Play Protect on.

For now, you install this preview from a computer, with a USB cable. It takes about 15 minutes. We're
working on an easier way.

**You need:** a Windows, Mac or Linux computer, and a USB cable that can transfer files (some only
charge).

### 1. Download two things to your computer

- **Saidia:** `saidia-0.1.apk`, about 121 MB, from the [latest
  release](https://github.com/getsaidia/saidia/releases).
- **Google's Platform Tools,** the small free program that installs the app:
  https://developer.android.com/tools/releases/platform-tools. Pick your computer's version and unzip
  it. You get a folder called `platform-tools`.

Move the Saidia file into the `platform-tools` folder.

### 2. Open a command window in that folder

- **Windows:** open the `platform-tools` folder, click the address bar at the top, type `powershell` and
  press Enter.
- **Mac:** open **Terminal**, type `cd` and a space, drag the `platform-tools` folder onto the window,
  and press Enter.
- **Linux:** right-click inside the folder and choose **Open in Terminal**.

### 3. Check the Saidia file

Type the line for your computer and press Enter:

| Computer | Type this |
|---|---|
| Windows | `Get-FileHash saidia-0.1.apk` |
| Mac | `shasum -a 256 saidia-0.1.apk` |
| Linux | `sha256sum saidia-0.1.apk` |

The long code it shows should match the SHA-256 on the release page (capital or small letters don't
matter). The same code is also published on https://saidia.app. This check catches a download that was
damaged or cut short.

If it doesn't match, delete the file and download it again. Don't install it.

### 4. Get your phone ready

1. Open **Settings > About phone** and find **Build number**. On Samsung it's under **Software
   information**. On Xiaomi and Redmi, use **OS version** or **MIUI version** instead.
2. Tap it **7 times**, until your phone says you're a developer.
3. Find **Developer options** in Settings. It's often under **System**, or **Additional settings** on
   Xiaomi and Redmi.
4. Turn on **USB debugging**. On Xiaomi and Redmi, also turn on **Install via USB**. Your phone may ask
   you to sign in to a Xiaomi account for that.
5. Connect the phone to the computer with the cable. Your phone asks whether to allow USB debugging. Tap
   **Allow**.

### 5. Install Saidia

Type this and press Enter. On Windows, start with `.\adb` instead of `./adb`.

```
./adb devices
```

You should see one line that ends in `device`. If it says `unauthorized`, unlock your phone and tap
**Allow**. If the list is empty, try another cable or USB port.

Then type:

```
./adb install saidia-0.1.apk
```

If your phone asks whether to install it, tap **Install**. When the computer says `Success`, unplug the
phone.

If your phone or a setting such as Samsung's Auto Blocker stops the install, please wait for the easier
way instead of turning your phone's protection off.

### 6. Open Saidia

Follow the steps in the app. On Android 13 or newer, your phone may first refuse to turn on
Accessibility. It says "Restricted setting" or "App was denied access". Close that message, then:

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

## Problems, questions and contributing

- **Found a bug?** Open an issue: https://github.com/getsaidia/saidia/issues. Say your phone's model
  and Android version. Please don't attach a saved run or a screenshot that shows someone's messages.
- **A question or an idea?** Start a discussion: https://github.com/getsaidia/saidia/discussions.
- **Found a security problem?** Don't open a public issue. See [SECURITY.md](SECURITY.md).
- **Want to help build it?** See [CONTRIBUTING.md](CONTRIBUTING.md).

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

The released app has no sign-in today. If sign-in is turned on in a build, it uses Google's libraries,
which aren't open source. This permission is for that case.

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

- **The name "Saidia", its logo and the character pictures.** They're Saidia's brand. Unchanged
  copies built from this source may include them; changed versions that you share must use their own
  name, logo and pictures. The full rules are in [TRADEMARKS.md](TRADEMARKS.md).
- **The "Hey Felix" model files** (`app/src/main/assets/wake/*.onnx`). They have their own licences:
  Saidia's classifier is under CC BY-SA 4.0, and the two openWakeWord models are under Apache 2.0. The
  credits are in [NOTICE.md](NOTICE.md). This is pending review by a licensing expert.
- **Saidia Cloud.** The server's code isn't in this repository, and the licence gives no right to use
  the running service.
- **Other people's work,** such as libraries and AI models. Each has its own licence.
