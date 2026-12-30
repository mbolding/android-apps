# mbCam

Turns the phone into a camera you can check from a browser. Leave it on a shelf or in a window, open its address on a computer or another phone, and you see live video. There is no cloud service and no account, just the phone and your browser, in the same paper-and-ink style as the other apps.

## Setting it up
1. Tap **start**. The first time, Android asks for the camera and for notifications.
2. Tap **show the picture, to aim it** and prop the phone up. Any way round is fine, the picture turns itself upright.
3. On another device on the same Wi-Fi, open the address under **Open in a browser**, such as `http://192.168.1.20:8080`.
4. Sign in with the password. mbCam made one up for you: **show** reveals it and **change** sets your own.

You can then lock the phone. Leave it plugged in. **stop**, in the app or on the notification, turns everything off.

## On the page
- **wide**, **main** and **4×** switch between the phone's back lenses. On the Pixel 10 Pro the last one is **5×**.
- **take a still** saves a full-size photo.
- **time-lapse** takes a frame every 2 seconds to 5 minutes until you press **stop**, then saves a video that plays 30 frames a second. An hour at one frame every 10 seconds makes 12 seconds of video. The lens stays put while it runs. You can close the page, it carries on.
- **Saved on the phone** shows the latest stills and time-lapses. Tap one to open it, or **save** to download it.
- Click the picture to fill the screen.

Stills go to **Pictures/mbCam** and time-lapses to **Movies/mbCam** on the phone, so they show up in Photos too.

## Away from home
With Tailscale on the phone and on the device you're watching from, use the address marked **Tailscale**. Don't open the port to the internet on your router.

## Privacy
- The camera is only on while someone is watching, the app is showing its picture, or a still or time-lapse is being taken. Close the page and it goes off a few seconds later.
- While mbCam runs there's a notification that says whether the camera is on and how many are watching. Android shows its own green dot too.
- **On Wi-Fi the page isn't encrypted.** Someone on the same network with the right tools could see the password and the picture. Use a password you don't use anywhere else. Over Tailscale the connection is encrypted.
- It only answers devices on your own network or VPN, never over mobile data, and five wrong passwords make a device wait half a minute.
- There's no sound.

## Good to know
- If the browser says the phone **refused to connect**, mbCam isn't running. Open it on the phone and tap **start**.
- It has to be started on the phone. Android doesn't let an app turn itself into a camera from the background, so after a restart, open mbCam and tap **start** again.
- If the phone dies during a time-lapse, the part it had is turned into a video the next time you start mbCam.
- If another app needs the camera, mbCam gives way and tries again every few seconds.
