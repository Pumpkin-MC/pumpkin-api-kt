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

Download the [latest stable Pumpkin release](https://github.com/Pumpkin-MC/Pumpkin/releases/latest) for your platform and make the binary executable. From the SDK root, pass its path to Gradle.

```sh
./gradlew -p tests wasmIntegrationTest -PpumpkinServerExecutable=/path/to/pumpkin
```

Set `PUMPKIN_SERVER_EXECUTABLE` to reuse the same binary across runs. Run `./gradlew -p tests verifyAll` with that variable set to include the JVM tests.

Each test starts a server on loopback in a fresh directory under `tests/build/wasm-integration/`.

- The callback test checks task cancellation, typed events, commands and cleanup on unload. Pumpkin keeps the command plugin’s library loaded until the server restarts.
- The IPC test sends binary messages and nested calls between two plugins. It checks error handling, unloads the peer and verifies that later sends fail. The peer deliberately throws one exception, which should appear once in the log.

If a test fails, check `server.log` in its directory. Set `PUMPKIN_LOAD_TIMEOUT_SECONDS` to change the default 900-second wait for a plugin to load.
