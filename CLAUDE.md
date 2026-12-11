# CapivaRDP (rdp-client-android): notes for agents

- Build only through Gradle with the memory limits in `gradle.properties` (JVMs at 1.5 GB, native
  jobs 3), wrapped in `systemd-run --user --scope -p MemoryMax=4G`, and never while
  `systemctl --user is-active lineage-build` says active. `-Pponte.abis=x86_64` for quick checks.
- No tests in this project (the user asked). Verify by building; runtime checks happen on the
  user's VM or devices.
- FreeRDP changes go to the fork (`external/freerdp`, branch `pc`, local clone at
  `/mnt/dados/android/lineage/external/freerdp`) as commits, then the submodule pin moves here.
  Never copy FreeRDP code into this repo. BoringSSL stays upstream and pinned; `scripts/patches/boringssl-*.patch` is applied to a copy at build time.
- Native bridge rules: one `PonteContext` per session; FreeRDP callbacks may come from any of its
  threads (`ponte_env` attaches); blocking prompts are answered through `SessionPrompt`. Lock order
  when drawing: update lock, then `windowLock`.
- Settings travel by FreeRDP name (`SettingsMapper.kt`); prefer adding a pair there over new JNI.
- Kotlin: tables over if/else (`DISPOSITIONS`, `ERROR_TEXTS`, `ROW_ACTIONS`, `TouchStrategies`),
  small functions, names start with an English verb or prefix; domain nouns may be Portuguese.
- UI text: English in `res/values`, pt-BR in `res/values-pt`; say what happened and what to do,
  short, never an em dash, no design explanations.
- Commits: no AI attribution lines. Do not push; the owner pushes after testing.
