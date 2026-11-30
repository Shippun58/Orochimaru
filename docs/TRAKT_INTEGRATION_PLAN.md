# Trakt integration — testing plan

**Status:** Evaluation only. No Trakt login, OAuth callback, token storage, or app UI is implemented in this phase.

## Current decision

Keep the tester build unchanged from a user-authentication perspective. The Development app can be used to validate the provider's developer configuration separately, but Sanin must not initiate Trakt authorisation until the policy and technical checks below are complete.

## Why the policy check comes first

Sanin is an entertainment discovery and playback app. Its current project documentation describes third-party extensions that can resolve streaming sources. Trakt's API terms and developer policies may restrict use of Trakt data in products that facilitate copyright infringement or unauthorised access to content. Removing built-in providers alone does not establish compliance if the wider product still promotes or integrates third-party sources.

Before implementation, review the latest Trakt API Terms, Developer Agreement, content rules and app-registration requirements against the actual tester build and intended release. If the use case is not clearly permitted, request written clarification from Trakt rather than trying to work around the restriction.

## Planned user-facing scope, if approved

- Connect/disconnect a Trakt account.
- Read the user's profile and supported library/list data.
- Sync supported watch progress and watched status.
- Support ratings only if permitted and clearly disclosed.
- Avoid comments, social actions, or write operations in the first iteration unless they are specifically needed and separately reviewed.

## OAuth design to implement later

1. Use Authorization Code with PKCE (S256); generate a fresh verifier and state for each attempt.
2. Use the registered Development redirect for internal testing only.
3. Validate returned state before exchanging the code.
4. Exchange the code using the verifier; never embed a confidential client secret in the Android APK.
5. Store tokens using Android Keystore-backed encrypted storage; handle expiry, refresh, revocation and disconnect.
6. Request the minimum scopes needed for the selected features.
7. Do not log authorization codes, access tokens, refresh tokens, or personal account data.

## Production release gate

- Trakt confirms the Sanin use case is allowed.
- Production app registration and redirect requirements are confirmed with current Trakt documentation.
- A real HTTPS domain and Android App Links association are configured only if required by Trakt's current production rules.
- Privacy policy is reviewed against the actual production data flows and published at a stable HTTPS URL.
- OAuth, token lifecycle, error handling, disconnect and account-data deletion are tested.
- No credentials or secrets are committed to Git.

## Explicitly out of scope for this tester phase

- No Connect Trakt button or login screen.
- No Android manifest callback or deep-link intent filter.
- No Trakt API requests from the app.
- No production redirect URL or domain purchase.
- No changes to AniList, MyAnimeList or Simkl authentication.

This document is a plan, not evidence of Trakt approval or a claim that the integration is compliant.
