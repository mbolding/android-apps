# mbDrawer

A port of Text Drawer, one of the Mac widgets in [my_web_clocks](https://github.com/mbolding/my_web_clocks/tree/main/desktop_widget): a drawer for pieces of text and pictures you want to keep for a while, in the same paper-and-ink style as the other apps. Each piece is a card showing when it came and from which app. The last twenty are kept, plus any you pin.

On the Mac you drag text onto a tab at the edge of the screen. On the phone it goes in the Android way:
- **Share** text or pictures from any app and pick **Drawer**. For text you've selected, tap **Share** in the menu that pops up.
- **Paste to Drawer** in Quick Settings keeps whatever you've just copied, words or a picture. Add it by pulling down Quick Settings, tapping the pencil, and dragging the tile up.
- **paste** in the app or on the widget does the same.
- In **split screen**, drag text or a picture from the other app onto mbDrawer's window.

A short note says **In the drawer**, and you stay where you were.

Like the Mac version, it never watches the clipboard. Things only go in when you send them, so a password you copy somewhere else never ends up in the drawer by itself.

## The drawer
- **Tap a card** to copy it. Its caption says *copied* for a moment.
- **Long-press a card** for **pin** / **unpin** (pinned cards stay past the last twenty), **edit**, **share** and **delete**. The long press also shows the card's full text, or its picture large. Pictures can't be edited.
- **clear** throws away every unpinned card (tap it twice).
- **undo** appears after a delete or a clear, and puts the cards back where they were. It stays until something new goes in the drawer or the app restarts.
- The same text or picture sent again moves up to the top and keeps its pin.
- **◐ / ○ / ●** cycles auto, light and dark.

## Widget
Long-press the home screen, choose **Widgets**, and find **mbDrawer**. It lists the cards, newest first, with the time each one came. Tap a card to copy it, **paste** to add what you've copied, or the title to open the app. It updates whenever the drawer changes and follows the phone's light or dark theme.

## Notes
- The cards and pictures are kept on the phone, inside the app, and nowhere else. A deleted picture's file goes a day later, in case you've just pasted or shared it. No permissions are needed.
- Android's select-text menu (ACTION_PROCESS_TEXT) was tried and left out: it didn't show up on the Pixel 6, and Android 17 may be phasing it out.
- On the Mac, dragging a card back out into an app is the main way to use it. On the phone, copy or share does that job.
