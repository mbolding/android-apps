# mbGopher: developer notes

A port of Gopher Browser, one of Mark's Mac apps in [my_web_clocks](https://github.com/mbolding/my_web_clocks/tree/main/desktop_widget) (`desktop_widget/Gopher`, Swift). Package `com.markbolding.pixelgopher`. AGP 9.5.3 / Gradle 9.6.0. Permission: INTERNET only.

## Mark's choices
- INTERNET permission agreed, and everything ported except telnet (2026-12-05). The Mac opens telnet in Terminal or its own small client; the phone has nowhere to hand it, so telnet links go to any app that takes `telnet://` with ACTION_VIEW, or the status line says there's none.
- App name uses the mb prefix, as all the apps do (it was PixelGopher; the package stays `com.markbolding.pixelgopher`).

## Design
- One activity, one `Browser` (the model) created in `onCreate` and kept across rotation by `configChanges`. State is Compose `mutableStateOf`, so the UI just reads it.
- Network code is blocking `java.net.Socket` on the IO threads, inside `Net.withSockets`: a watcher coroutine closes every socket the request opened when the job is cancelled, which is what wakes a blocked read. Connect timeout 15 s, read timeout 30 s ("The server stopped answering.").
- Raw sockets aren't touched by Android's cleartext-traffic rule, so no network security config is needed.
- Gemini TLS uses a custom `X509TrustManager` (`Tofu`): the SHA-256 of the leaf certificate is remembered per `host:port` in the `pixelgopher_servers` prefs. A new fingerprint passes if Android's default trust manager accepts the chain; otherwise `CertificateChanged`. SNI is set from the host. No hostname check, as on the Mac.
- URLs are strings parsed with `java.net.URI`, with `Url.loose` escaping spaces and non-ASCII first. URI quirks handled in `Uris`: hosts with underscores (no `host`, so read from the authority), and a bare `?query` link, which URI resolves without the last path segment.
- Percent-escaping is done by hand (`Url.escape`) so `+` stays `+` and the gopher `%09` before a search's words round-trips.
- Wide gopher menus and unwrapped text: `WideColumn` measures one monospaced character, sizes a `LazyColumn` to the longest line, and puts the whole list in one `horizontalScroll`, so every line scrolls together.
- Back and forward keep each page (`Place`: the parsed page, its bytes and its `Spot`, the scroll states), so nothing is fetched again. Up to about 48 MB of pages are kept, nearest first; the rest keep only their spot and are fetched. Failed pages aren't kept, so going back to one tries again. The lists are in memory only, as before.
- Saving uses ACTION_CREATE_DOCUMENT (`SaveDocument` contract in the activity). `Browser.askWhereToSave` launches it, `saveTo(uri)` writes; FTP files stream straight to the file however large. A failed save deletes the half-written document.
- The home page is in prefs as `home` (default `gopher://sdf.org/`), the last page as `last`, bookmarks and history as JSON under `bookmarks` and `history`, plus `theme`, `zoom` and `wrap`.

## Files
- `Net.kt`: `Sockets`, `Net` (withSockets, connect, secure, request, readAll, describe, text decoding, sizes) and `Url` escaping.
- `Gopher.kt`: `Address` (gopher URLs, RFC 4266), `Kind` (item types with their marks), `Item`, menu and text parsing, fetch.
- `Gemini.kt`: `Reply`, `GemLine`, `Uris`, `KnownServers`, `Tofu`, `Gemini` (fetch, gemtext), plus `Spartan` and `Finger`.
- `FTP.kt`: anonymous FTP session (EPSV then PASV, data to the control host), MLSD and LIST parsing (Unix and DOS), natural sort.
- `StartPages.kt`: `about:gemini` and `about:ftp`, copied from the Mac.
- `Browser.kt`: `Location`, `Page`, `Visit`, `Spot`, `Place`, `Bookmarks`, `History`, `Browser`.
- `MainActivity.kt`: look block, activity, `BrowserScreen`, `PageView`, `MarksScreen`, `HistoryScreen`.

## Checked
- Parsers and the wire code were tested in a throwaway JVM unit test (not committed): gopher, Spartan and finger against local socket servers, Gemini against `openssl s_server` with a self-signed certificate (first use remembered, a changed fingerprint stopped), FTP against pyftpdlib (folder, file, streamed download, missing path, non-anonymous user refused). The cloud sandbox can't reach real servers on ports 70, 79, 300 or 1965, so the first real-world run is on the phone.

## Not ported
- Telnet (see above), find in page (⌘F), opening a link in a new window, and the Mac's menu of recent pages (history covers it).

## Ideas
- Find in page, a client certificate for posting to Bubble and Station, a home-screen widget of bookmarks.

## Selecting text
Menus and Gemini pages are wrapped whole in a `SelectionContainer`, and each link row is wrapped in `DisableSelection`, so a long-press on a link still opens the link sheet while a long-press anywhere else starts a text selection. Text files were already selectable. Selection can only reach lines the lazy list has composed, so a very long drag past the screen may stop short.
