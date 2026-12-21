# ADR 0011: Gemini through the Interactions API, key storage, model choice and the offline gate

Date: 2026-12-21 · Status: accepted · Milestone: M07

## Context
M07 adds the first online translation engine. Since planning, Google changed several things the plan relied on (checked on
ai.google.dev on 2026-12-21, error formats also against the live service with a wrong key):

- The **Interactions API** is generally available and Google's primary API; `generateContent` is "legacy, fully supported".
- Interactions are **stored by default** (55 days on the paid tier, 1 day on the free tier).
- New keys are **authorization keys**. Their format is not documented, and they can take a minute to start working.
- The newest models (Carbon, Neon, Helium) no longer have "Flash" in their name, and new models ignore `temperature`.
- Tink deprecated `AndroidKeysetManager`.

## Decisions
1. **Interactions API over plain REST**, `store=false`, structured output with a JSON schema, `thinking_level` low (the one
   level every text model accepts; dropped if a model refuses it), 16 384 output tokens at most. Google's SDK is not used: the
   app needs two small JSON calls, and all of them must pass the offline gate.
2. **The prompt is engine-neutral** (`:translate:api`, plain Kotlin): `TextModel` answers a prompt, `PromptedProvider` builds it,
   checks the answer and asks for one repair. M08's on-device model plugs in at `TextModel`.
3. **Page text is data.** It only appears as JSON string values in the input, never in the instructions.
4. **Model choice.** The picker shows the live list without models for images, speech and so on (the list has no field for that,
   so words in the ids decide). Automatic uses Google's own moving name for the latest Flash model if the list has it, else the
   newest stable Flash, else the first stable model. No id is written in the code. A retired chosen model stops with a clear message
   and the picker; automatic choice moves on by itself.
5. **Key storage.** Tink's `AndroidKeystore` AEAD (AES-256-GCM, key made inside Android Keystore), in a settings file of its own.
   A key is saved only after Google accepted it. The UI state never holds it; the field does not save its text.
6. **Redaction by value.** Every secret that passes through the store is registered with the log redactor, because a pattern
   cannot be trusted for an undocumented format. Patterns for both known formats stay as a second net.
7. **One way to the network.** `:core:network` owns the only OkHttp client; its interceptors and call tracker enforce offline mode
   for new, running and redirected calls. `OfflineModeTest` fails if any other module opens a connection.
8. **The key stays with Google's host**: header only, never in a URL, and redirects are not followed.

9. **Several keys (added after the first phone run, where the only key had no credit left).** Failures that belong to a key switch to
   the next one; the key rests and is tried again later. Google counts limits per project and its API terms forbid getting around
   them, so this is meant for keys with different billing (a paid and a free one, say), and the screen says so.

## Consequences
- The app has not yet made a successful real translation in development: the sandbox has no key. Requests follow the API reference
  and are tested against a local server. The Test button and `check.ps1 -WithCloud` prove it with the user's key.
- If Google renames its moving Flash name, automatic choice falls back to the newest model with Flash in its id, which may be an
  older generation. The user can always pick another.
- On the free tier Google may use the text to improve its products; the settings screen says so.
- Translation quality is measured in M08 (against the on-device model) and M15.
