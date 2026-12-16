# Kotlin SDK tests

Run the helper suites from the repository root. They use JVM test doubles and do not require a published SDK or a Pumpkin server.

```sh
./gradlew -p tests unitTest
```

The combined report is at `tests/build/reports/unit-tests/index.html`.

## Build the Wasm plugins

Publish the development packages to a temporary Maven repository, then build and validate both plugins against those packages.

```sh
export PUMPKIN_CI_REPOSITORY="$(mktemp -d)"
./gradlew :api:publishToMavenLocal :gradle-plugin:publishToMavenLocal \
  -Dmaven.repo.local="$PUMPKIN_CI_REPOSITORY"
./gradlew -p tests :component:check :component-peer:check
```

Keep the variable set for the live tests. If you already published the SDK to Maven Local, use `-PwithWasmTests` to enable the component projects without setting `PUMPKIN_CI_REPOSITORY`.

## Run against Pumpkin

Build the Pumpkin commit pinned by `pumpkinHostRevision` in [tool-versions.properties](../gradle/tool-versions.properties) with `cargo build --locked -p pumpkin`. From the SDK root, run the following commands with the path to that checkout.

```sh
.github/scripts/check-host-wit.sh /path/to/Pumpkin/crates/pumpkin-plugin-wit/v0.2
./gradlew -p tests wasmIntegrationTest \
  -PpumpkinServerExecutable=/path/to/Pumpkin/target/debug/pumpkin
```

You can also set `PUMPKIN_SERVER_EXECUTABLE` or run `verifyAll` to include the JVM suites.

Each test starts a fresh server on loopback with its own directory under `tests/build/wasm-integration/`. The first plugin exercises task cancellation, typed events, commands and unload cleanup. Pumpkin keeps the command plugin’s library loaded until restart even after cleanup. The IPC test verifies binary messages, nested calls and error handling, then fully unloads a command-free peer and checks that further sends fail. It expects one logged exception from the peer.

Inspect `server.log` in the test directory if a check fails. Set `PUMPKIN_LOAD_TIMEOUT_SECONDS` to change the default 900-second wait for a plugin to load.

## CI

The Wasm host integration job compares the SDK's WIT with the pinned host before building Pumpkin. Update the WIT submodule and host pin together. The workflow accepts a full commit SHA or branch in `pumpkin_revision` for manual compatibility checks. The SDK and the server must use matching `pumpkin:plugin@0.2.1` definitions.
