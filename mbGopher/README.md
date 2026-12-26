# mbGopher

A port of Gopher Browser, one of the Mac apps in [my_web_clocks](https://github.com/mbolding/my_web_clocks/tree/main/desktop_widget): a browser for gopherspace, the menus-and-text internet that SDF and others still run, and for its neighbours, in the same paper-and-ink style as the other apps.

It speaks five protocols:
- **Gopher** (`gopher://host/`, port 70). Menus are set in a monospaced font, as their ASCII art expects, with each link's type as a red mark beside it: **▸** a menu, **¶** a text file, **?** a search, **▣** a picture, **↗** a web link, **↓** a file to save. Wide menus scroll sideways.
- **Gemini** (`gemini://host/`), gopher's successor over TLS. Pages are set in serif type with their headings, lists and quotes, links one to a line (**→** Gemini, **▸** gopher, **↗** the web), and preformatted blocks kept monospaced. Redirects are followed, up to five.
- **Spartan** (`spartan://host/`, port 300), gemtext over plain TCP. Its **✎** links ask for words first and send them, which is how Spartan does searches and guestbooks.
- **Finger** (`finger://host/user` or `finger://user@host`), what a Unix host like SDF says about a user, or who's on.
- **Anonymous FTP** (`ftp://host/path`). Folders are lists with sizes and dates, folders first. Text files and pictures open in the app, anything else is saved where you choose. It only logs in as `anonymous`, never with your address, because FTP sends passwords unencrypted.

## Getting around
- It opens on the last page you were on, or at first on SDF's gopher server. Tap the address at the top to type a new one: `gopher://sdf.org/1/maps/`, `gemini://geminiprotocol.net/`, or just a host name for gopher.
- **Tap a link** to follow it. **Long-press a link** to see where it goes, with **open**, **copy**, **share** and **bookmark**.
- **Long-press any other text** to select it and copy, on menus, text files and Gemini pages. Drag the handles to select more.
- The bar at the bottom: **‹ ›** back and forward (the phone's back gesture goes back too), showing the page as you left it, scrolled to the same place, without asking the server again (**more**, then **reload**, does that), **home**, **☆** to bookmark the page (**★** when it is), **marks** for your bookmarks, **history** for the last hundred pages, and **more**.
- **more** opens a second row: **reload** (or **stop** while loading), **up** in an FTP folder, **copy** and **share** the address, **save** the page as the server sent it, **set home**, **A− / A+** for the text size, **wrap** for whether text files wrap to the screen or scroll sideways, and **◐ / ○ / ●** for auto, light and dark.
- A search, or any question a Gemini page asks, shows a field for the words. Veronica-2 in the bookmarks searches all of gopherspace, Kennedy searches Gemini, and TLGS searches Gemini and Spartan.
- Two start pages are built in, among the bookmarks: `about:gemini`, places to begin in Geminispace, and `about:ftp`, the anonymous FTP archives that are still open.
- In **marks**, long-press a bookmark to rename it, move it up or down, or delete it.
- Links to `gopher://`, `gemini://`, `spartan://`, `finger://` and `ftp://` in other apps open here. Web links, mail links and telnet links open in whatever app on the phone handles them.

## Certificates
Gemini servers mostly sign their own certificates, so mbGopher remembers the first one each server shows, the way SSH remembers hosts. If a server later shows a different one that Android itself doesn't vouch for, the page stops and says so, with **trust the new certificate** to accept it. Pages that ask for a client certificate aren't supported.

## Notes
- The one permission is Internet access. Bookmarks, history and remembered certificates stay on the phone.
- Telnet sessions aren't built in, as there's no Terminal to hand them to. A telnet link opens in a telnet or SSH app if you have one that takes `telnet://` links.
