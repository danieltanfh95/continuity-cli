# continuity-cli

The parent `continuity` dispatcher for the [continuity-*](https://github.com/danieltanfh95?tab=repositories&q=continuity-) plugin family.

- **`continuity install --include <names>`** — install one or more plugins via [`bbin`](https://github.com/babashka/bbin).
- **`continuity <plugin> [args...]`** — run any `continuity-<plugin>` executable on PATH. Stdio is inherited; exit code is propagated.

This repo owns only the parent binary, the installer, and a thin dispatcher. The plugins themselves live in their own repos and ship their own binaries.

## Quick start

```sh
# 1. Install the dispatcher (this script bootstraps bb if absent).
curl -fsSL https://raw.githubusercontent.com/danieltanfh95/continuity-cli/main/install.sh | sh

# 2. Install the plugins you want.
continuity install --include witness,auth

# 3. Use them.
continuity witness ping
continuity auth init
```

Homebrew (once the tap is published):

```sh
brew install danieltanfh95/tap/continuity
continuity install --include witness,auth
```

## What's installed where

```
~/.local/share/continuity-cli/      ← dispatcher source (bb.edn, src/, bin/, resources/)
~/.local/bin/continuity              ← shim that invokes bb against the dispatcher
~/.local/bin/continuity-<plugin>     ← per-plugin binaries dropped by bbin install
```

Override with `CONTINUITY_INSTALL_DIR` and `CONTINUITY_BIN_DIR` if you want them elsewhere.

## Known plugins

| Plugin | What it does | Repo |
|---|---|---|
| `auth`    | cryptographic device-continuity client (`continuity auth init`, `sign`, `curl`, `wget`, `show`, `admin`) | [continuity-auth](https://github.com/danieltanfh95/continuity-auth) |
| `witness` | delegation-and-audit primitive for AI-agent action chains (`continuity witness ping`, `issue`, `exercise`, `verify`, …) | [continuity-witness](https://github.com/danieltanfh95/continuity-witness) |

Anyone can ship a `continuity-<name>` binary — name it, drop it on PATH, and `continuity <name>` dispatches automatically. Plugin names must match `^[a-zA-Z0-9][a-zA-Z0-9_-]*$` (no traversal).

## Why a parent CLI

Auth and witness are independent primitives but share an install/discover surface. Without a parent dispatcher, every plugin would need its own installer, its own brew formula, and users would juggle `continuity-witness` and `continuity-auth` as separate binaries. The parent flattens that:

- one install path,
- one help surface (`continuity --help` → plugin list, `continuity <plugin> --help` → plugin verbs),
- no source-level coupling between plugins (the dispatcher resolves PATH; it does not require any plugin's namespaces).

## Architecture

```
~/.local/bin/continuity
   │
   ▼
bb --config ~/.local/share/continuity-cli/bb.edn  bin/continuity
   │
   ▼
continuity-cli.dispatch/main
   │
   ├─── "install" ─→ continuity-cli.install/run-install
   │                     └─→ bbin install https://github.com/<repo>.git --as continuity-<bin>
   │
   └─── "<plugin>" ─→ PATH search for `continuity-<plugin>`
                          └─→ ProcessBuilder spawn, stdio inherited, exit code propagated
```

The dispatcher is babashka-loadable and JVM-loadable; it has no runtime deps beyond `clojure.tools.cli` (for `install`-subcommand option parsing) and the JDK.

## Direct invocation

If a user installs only a plugin (e.g. `bbin install io.github.danieltanfh95/continuity-witness`) without installing continuity-cli, it still works:

```sh
continuity-witness ping     # equivalent to: continuity witness ping
continuity-auth init        # equivalent to: continuity auth init
```

This is intentional. Plugins ship their own `continuity-<plugin>` binary that does not depend on continuity-cli being installed. The parent dispatcher is a *convenience layer*, not a hard requirement.

## Dev

```sh
clojure -M:test     # kaocha suite
clojure -M:lint     # clj-kondo
bb continuity --help
```

## License

MIT — see [LICENSE](LICENSE).
