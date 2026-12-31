# Libra

**Libra** is a free e-book finder and reader for **iPhone** (Swift / SwiftUI) and **Android** (Kotlin / Jetpack Compose).
It finds books in free, legal catalogs, shows them as a bookshelf, opens many DRM-free formats, and lets you "deep mine" your books: search inside them, extract chapters, and get summaries and answers on the device.

- iOS app: repository root (`Sources/`, `project.yml`)
- Android app: [`android/`](android)
- Licence: [GNU GPL v3 or later](LICENSE) (since 1.4) · see [NOTICE](NOTICE) · read the [disclaimer](DISCLAIMER.md): Libra only uses free, legal sources.
- Libra 1.4 includes code from [Asabunko](https://github.com/Stiven-Gjekaj/Asabunko) by Stiven Gjekaj, GPL-3.0: the warm dark and paper look, the comic and manga reader (paged left to right or right to left, two-page spreads, border crop, webtoon scroll), CBZ / CBR / CB7 / CBT and folder import with ComicInfo.xml, the OPDS catalog browser with Komga/Kavita page streaming, the Suwayomi client for your own server, and the Continue reading widget. Libra 1.5 adds Asabunko's plugin loaders (LNReader JavaScript plugins, Aidoku sources, Paperback 0.9 extensions) **behind a legal-sources guard**: see Plugins below.

> Version 1.1 (iOS build 2, Android versionCode 2). These builds are **unsigned (iOS) / self-signed (Android) and have not been tested on a device yet.**

## New in 1.1

- **Apple Books–style PDF reader** on iPhone/iPad and Android (see the formats table).
- **Book details** for every book: cover, author, first published, original language, about, subjects, pages, reading time, rating (Open Library / Google Books, “No ratings yet” otherwise), ISBN-13/10 (tap to copy), editions (count, first/latest, list with publisher, language and ISBN). Sources: Open Library, Google Books, Wikipedia/Wikidata, Gutendex, and the file itself (EPUB package, PDF info and first page). When those are thin, the on-device model (Apple Intelligence / Gemini Nano, never the cloud) quietly adds a summary, themes and genre from the book's own text; a small source note says which parts came from it. Ratings, ISBNs, covers, links and sales figures never come from AI.
- **Search the web in every language** from a book's page: the title as typed plus its other-language titles (Wikidata, Open Library editions), DuckDuckGo / Bing / Mojeek pages, Internet Archive and Google Books free e-books. Every result shows where it was found; links Libra checked are marked **Direct file** (with format and size), the rest **Page only**. Pirate sites stay blocked and nothing downloads until you tap.
- **World libraries** as live sources: Library of Congress, World Digital Library (LoC), Gallica (BnF), National Diet Library, Google Books, Wikisource in more languages, HathiTrust (by ISBN). Libraries without a free API (British Library, Europeana, DPLA, Trove, DDB, Polona, Delpher, Qatar Digital Library, Bibliotheca Alexandrina, WorldCat) open as “Search on …” links.
- **Streaming search** everywhere: results appear as each source answers, with progress, per-source chips and Stop; 12-second limit per source.
- **ISBN search** (typed; camera scan on iPhone with VisionKit), **format badges** on every cover, **download buttons** where a direct file exists, and a **Coptic History · تاريخ الكنيسة القبطية** shelf (public-domain Internet Archive items).

## Plugins (1.5): licensed sources only

Settings › Plugins accepts the same repository lists as Asabunko (LNReader `plugins.min.json`, Aidoku `index.min.json`, Paperback 0.9 `versioning.json`): paste a URL, then install, update or remove plugins, and browse each plugin (Popular, Latest, Search, series, chapters). Comics open in Libra's comic reader; novel chapters become an HTML book on the shelf and open in Libra's reader.

The guard (`LibraCore/Sources/LibraCore/Plugins/PluginGuard.swift`, `android/.../PluginGuard.kt`, lists in `Shared/plugin_allowlist.json` and `Shared/sources.json`):

- A plugin may run only while every host it contacts is a host of Libra's legal source registry or of the curated allowlist of official sites (each entry carries a source note), or the user's own server on the local network, and is not on the pirate blocklist (the blocklist always wins).
- It is enforced at the network layer on **every** request of a plugin, every redirect hop and every cover/page image, not only at install. The first refused request stops the plugin, marks it Blocked and deletes its code.
- A plugin for any other site installs as **Blocked — not a licensed source**, with a short reason, and never runs. Web views are refused to plugins. There is no setting to turn the guard off.
- iPhone: LNReader, Aidoku and Paperback. Android: LNReader and Paperback (QuickJS); Aidoku (WebAssembly) is iPhone-only for now.

## Features

### Discover: a gallery and a bookshelf
- Spotify-style shelves of cover tiles: **Popular**, **New on Standard Ebooks**, **Classics**, **Arabic books · كتب عربية**, **Arabic Christian books · مكتبة مسيحية عربية**, **Internet Archive · كتب مسيحية عربية**, **Christian & spiritual**, **Children's**, **Science**, **Open access (OAPEN)**, and **By subject** chips.
- Covers come from each source; books without one get a generated gradient cover.
- **Continue reading** row with progress.
- **My Shelf**: your library as a wooden bookshelf or a grid (toggle).

### Arabic Christian books
- **الكتاب المقدس (ترجمة فان دايك)**: the public-domain Arabic Van Dyck Bible from Arabic Wikisource, assembled into one book (one chapter per book of the Bible), plus single books (the four Gospels, Psalms, Genesis, Proverbs, Romans).
- An **Internet Archive** shelf from the advancedsearch API: `language:ara` + Christian / Coptic / قبطي / مسيحي / الكنيسة / الكتاب المقدس subjects, **only** items whose files are openly downloadable and public domain (published before 1929) or openly licensed (`licenseurl` set); lending-only collections are excluded. Each item is labelled with its source and licence.
- Arabic search terms work everywhere (tashkeel is ignored; alef / ya / ta marbuta forms are unified).

### Arabic Christian web libraries · مكتبات مسيحية
Tiles that open these sites in Libra's **built-in browser** (Arabic RTL as the site provides it, back / forward, reload, share, open in Safari / Chrome, bookmark):

| Site | Link |
|---|---|
| St-Takla · موقع الأنبا تكلا | https://st-takla.org/faq/site/sitemap.html |
| Jesox | https://jesox.com/ |
| Pope Shenouda III writings | https://popeshenouda.org.eg/articles-and-other-writings/ |
| Christian Library | https://www.christianlib.com/42670.html/ |
| Qenshrin | https://www.qenshrin.com/archives/16283 |
| Coptology Theology | https://www.coptology.com/Theology/index.html |
| CopticChurch.net Books | https://copticchurch.net/books |
| Open Internet Archive | https://archive.org/download/ |

These are copyrighted sites: **Libra does not scrape, mirror, index or bulk-download them.** When *you* tap a file the site itself offers (PDF / EPUB / DOCX / MOBI / FB2…), Libra's download manager saves it, adds it to My Shelf and the deep-mine index, and opens it in the reader. You can add your own sites as bookmarks (from the browser's bookmark button or Settings › My web libraries).

### Search and "Where to find it"
- **Federated search** across only free, legal, no-API-key catalogs: Project Gutenberg (Gutendex, falling back to gutenberg.org OPDS), Standard Ebooks, Open Library + Internet Archive (open, downloadable items only), DOAB, OAPEN, English and Arabic Wikisource, and any **OPDS catalog** you add by URL.
- Results are **de-duplicated into works** (fuzzy, Arabic-normalized title + author) with "Found in N sources".
- A book's page lists **Where to find it**:
  1. every catalog that has it, with formats, size (when the server reports it), **Download / Read**, a one-tap **Open** for the source's direct file link, and **Open page**;
  2. a **Search on ‹site›** row for every web library and your bookmarks, opening that site's own search (its search URL when it has one, otherwise a DuckDuckGo `site:` search) in the built-in browser — links only;
  3. **Search the web** (only when you tap it): DuckDuckGo HTML results for the title/author (+ Arabic variant) with `filetype:pdf` / `filetype:epub` and your web-library domains. Libra then **verifies each hit on the phone** (HTTP 200/206, real PDF/EPUB/DOCX bytes rather than an HTML landing page, title fuzzy-match) and shows **only the verified, working files** with domain, format, size and **Open**. Dead links, landing pages, ads and short links are dropped; a blocklist excludes LibGen, Anna's Archive, Z-Library/singlelogin, PDF Drive, Sci-Hub, file lockers and similar.
- **Add by link**: paste any direct book URL and Libra downloads and opens it.
- **Show Islamic content** (Settings) is **off by default**: Islamic books are hidden from shelves and search.

### Formats (DRM-free only)
| Format | Support |
|---|---|
| EPUB 2/3 | Reflowable reader: font size, dark / sepia / light themes, serif / sans, table of contents (nav or NCX), bookmarks, highlights |
| PDF | Apple Books–style reader (1.1): full-screen pages, tap to show/hide controls, page-by-page or vertical scroll, two-page spread in landscape on tablets, pinch / double-tap zoom, thumbnail scrubber (“Page X of Y · N left in chapter”), contents (outline, bookmarks, notes, page grid), full-text search with snippets, highlights in 5 colours, underline and notes, Original / Sepia / Gray / Night themes, brightness, last page and settings remembered per book. iOS: PDFKit. Android: PdfRenderer + pdfbox-android text positions for selection and highlights |
| TXT, HTML / XHTML | Converted to chapters (by headings) |
| FB2 (and FB2 in zip) | Converted to chapters, embedded images kept |
| MOBI / AZW3 / PRC | DRM-free, PalmDOC-compressed: text and structure (images are skipped in 1.0). HUFF/CDIC-compressed and DRM books are refused with a message |
| CBZ | Comic page viewer (RTL paging for Arabic) |
| CBR | Only when it is really a zip; RAR-compressed CBR is **not supported** in 1.0 |
| DOCX | Text and headings |
| DjVu | **Not supported** in 1.0 (for Internet Archive items Libra downloads the PDF or text instead) |
| DOC (old Word) | Not supported |

Import from **Files** / the **share sheet** ("Open in Libra") on iOS, and **Open with / Share** or the folder button on Android.

### Deep mine
- Every downloaded book is indexed on the device (full text per chapter; per page for PDFs).
- **Search inside one book or your whole library** with snippets; tap a result to jump to it (the passage is highlighted).
- **Chapter extraction**: share any chapter as plain text.
- **Summaries and questions**: on iOS 26 iPhones with Apple Intelligence, Apple's on-device Foundation Model (weak-linked; older iOS uses the fallback). On Android, Gemini Nano through ML Kit GenAI (AICore) on supported phones. Everywhere else an **extractive** summary (the most representative sentences) and the closest passages for a question.

### Reading
- Progress, **Continue reading**, resume per book (chapter + position, or page).
- **Arabic RTL** layout for Arabic books (chapter arrows and comic paging follow RTL).
- **Read aloud** with the system text-to-speech voice (Arabic or the device language).

## Sources

| Source | What Libra uses | Notes |
|---|---|---|
| Project Gutenberg | `gutendex.com/books` (search, topic, language); `gutenberg.org/ebooks/search.opds` fallback | EPUB 3 with images, text fallback |
| Standard Ebooks | public Atom feed `feeds/atom/new-releases`, catalog search page `/ebooks?query=` | Downloads the single-page XHTML edition (EPUB downloads may ask for human verification) |
| Open Library | `search.json?ebook_access=public&has_fulltext=true` | Files come from the linked Internet Archive scan, only when it is not lending-only |
| Internet Archive | `advancedsearch.php`, `metadata/{id}` | `mediatype:texts`, excludes `inlibrary/printdisabled/lendinglibrary`, requires a `licenseurl` or a date before 1929 |
| DOAB / OAPEN | DSpace REST `/rest/search` | Open-access academic books (PDF/EPUB bitstreams) |
| Wikisource (en, ar) | MediaWiki search + parse API | Index pages are assembled from their linked parts |
| OPDS | any Atom/OPDS feed you add | acquisition links + OpenSearch when offered |

No API keys are needed. No pirate sources are used.

## Install

### iPhone (sideload, unsigned IPA)
The IPA is built by GitHub Actions ("Build unsigned IPA", Xcode 26 on `macos-15-intel`) and is **not signed**. Install it with **SideStore** or **AltStore** (they re-sign with your Apple ID): open SideStore/AltStore › My Apps › **+** › pick `Libra-iOS.ipa`. With a free Apple ID the app must be refreshed every 7 days. Requires iOS 17 or later (since 1.4); Apple Intelligence features need iOS 26 on a supported iPhone.

### Android (APK sideload)
Download `Libra-android.apk`, open it, and allow "Install unknown apps" for your browser or file manager when asked. Requires Android 8.0 (API 26) or later. The APK is signed with Libra's own release key.

## Building
- **iOS**: `brew install xcodegen && xcodegen generate`, then build the `Libra` scheme (or let the workflow in `.github/workflows/build.yml` do it). Bundle id `com.johnsaad.libra`, version 1.1 (2).
- **Android**: in `android/`, `./gradlew assembleRelease` (JDK 17, Android SDK 34). Release signing reads `android/keystore.properties` (not committed); without it the build falls back to the debug key. Application id `com.johnsaad.libra`, version 1.1 (2).

## Status
Version 1.1: the Android APK is compiled and signed; the iOS IPA is built by the GitHub Actions workflow. Neither has been **tested on a device** yet. Please report problems in Issues.
