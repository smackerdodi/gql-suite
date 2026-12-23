# gql-suite

**A GraphQL tab for Open Suite's message editors.** Any request editor — the
proxy history, the repeater, intercept, any view with a request — that holds
a request whose body is JSON with a string `query` field shows a
**GraphQL** tab beside *Pretty*, *Raw* and *Hex*, with the query
pretty-printed and, in an editable editor, editable in place.

This is a similar to the Burp Suite extension *graphql-raider* to Open Suite's extension API. It adds no tool tab of its own, no window and no "send to" entry, and nothing to the View menu: the GraphQL tab lives inside the editors, exactly where the Burp extension puts it.

## What you get

- A **GraphQL** tab in every Open Suite request editor, shown only for GraphQL requests. Requests that are not GraphQL simply do not get it.
- The query, pretty-printed two spaces a level, with the variables pretty-printed below it.
- In an editable editor (the repeater's) both areas are editable, and the edits go straight into the request the editor holds: the edited field is replaced where it stood, every other body field (an `operationName`, a custom token, anything) keeps its place and bytes, and `Content-Length`   stays in step. Sending the request is the repeater's job.

## Requirements

- Open Suite, the **2026-12-18 build or newer**. The editor-tab extension API (`SuiteContext.registerEditorTab` and `opensuite.core.ExtensionHooks`) first appears in that build; older builds cannot load the extension.

## Install

1. Take `gql-suite.jar` from this repository (or from Releases, if one is attached).
2. In Open Suite: **Extensions > Installed > Add**, and choose the jar.
3. Open any GraphQL request — the **GraphQL** tab is beside *Pretty*, *Raw* and *Hex*.
**OR** You can build it yourself as described below 

## Building from source

Open Suite ships a complete JDK 25 (`runtime/bin/javac`), so you need no
other toolchain. The suite's classes are Java 25, so any JDK older than 25
cannot compile against them — use the bundled one, or a JDK 25 of your own.

### Windows, with the build script

```bat
build.bat "C:\path\to\OpenSuite"
```

or set `OSROOT` once and run it bare:

```bat
set OSROOT=C:\path\to\OpenSuite
build.bat
```

### Linux / macOS, with the build script

```sh
./build.sh /path/to/OpenSuite
```

or set `OSROOT` once and run it bare:

```sh
export OSROOT=/path/to/OpenSuite
./build.sh
```

If your browser downloaded the script rather than running it, mark it
executable first: `chmod +x build.sh`.

## How it works

gql-suite registers an editor-tab factory with the suite (`SuiteContext.registerEditorTab`, in the extension's `init`). For every
request editor the suite asks the factory for a tab; request editors get
one, response editors get none. The tab is offered only when `enabledFor`
sees a JSON body with a string `query` field. While the tab is selected,
the editor hands the message over with `setMessage` and takes edits back
with `edited`; what `edited` returns replaces the request the editor
holds. The suite calls these hooks on the extension's own thread, so the
editor stays responsive even if a hook is slow.

gql-suite adds no tool tab of its own and no entry to the View menu: after
loading, the GraphQL tab inside the editors is its entire UI. (Open Suite
requires every extension to declare at least one tab at load time, so
gql-suite declares one that removes itself the moment the suite installs
it - through the suite's own tool-removal path, so the strip, the tool
list and the View menu are all rebuilt without it, while the editor hooks
stay live.)

## Credits

- The Burp Suite extension *graphql-raider*, of which this is a functional
  port: same detection rule, same tab, same behaviour.
- Open Suite's Extender APIs panel, which documents the whole extension
  contract in-app.

## Licence

MIT. See [LICENSE](LICENSE).

## Known limitations

- **The tab appears only for a JSON body with a string `query` member.** A
  GraphQL request sent as a GET with the query in the URL, as form fields, or
  as a batch array gets no tab.
- **It reads and writes the `query` and `variables` members and leaves every
  other member alone**; a body whose JSON is not an object of members (an
  array, a bare string) is left as it is.
- **A block string (`"""…"""`) is copied through untouched.** Its indentation
  is part of the value, so the tab does not re-indent it; the rest of the query
  is re-indented two spaces a level.
- **Editing re-serialises the members it changed**, so a body whose other
  members were written with unusual whitespace is normalised where those
  members sit, not where it did not touch them.
- **It is a formatter, not a parser.** It does not validate the query, resolve
  fragments, or know the schema; a malformed query is shown as written.
- **The `variables` box takes JSON as typed.** Text that is not JSON is stored
  as a JSON string rather than refused.

