# Publishing to Google Play from the CLI

Uploads and test-track releases go through the Google Play Developer API
(androidpublisher v3). Production releases are not possible from the CLI: the
service account has no production permission, so publishing to the Store stays
a manual act in the Play Console.

## Access on this machine

- Key: `~/.config/google-play/amicoscript-publisher.json` (never commit it).
- Token: `python3 ~/.config/google-play/get_token.py` prints an access token
  with the right scope. `gcloud auth print-access-token` does not: its token
  lacks the `androidpublisher` scope and the API answers 403.
- Service account: `amicoscript-publisher@amicoscript-publishing.iam.gserviceaccount.com`
  (GCP project `amicoscript-publishing`). In Play Console it is an active user
  with only "Rilascio di app per i canali di test".
- Package: `org.amicoscript`. Play Console developer ID `9016026038098074810`,
  app ID `4976341309318643375`.

## Flow

An edit groups the changes; nothing takes effect until `:commit`.

```bash
PKG=org.amicoscript
TOKEN=$(python3 ~/.config/google-play/get_token.py)
API=https://androidpublisher.googleapis.com/androidpublisher/v3/applications/$PKG
UPLOAD=https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/$PKG

# 1. open an edit
EDIT=$(curl -s -X POST -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" -d '{}' "$API/edits" | jq -r .id)

# 2. upload the signed AAB, built with mobile/android/Tools/build-play-bundle.sh;
#    the answer must show the versionCode you expect
curl -s -X POST --data-binary @app/build/outputs/bundle/release/app-release.aab \
  -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/octet-stream" \
  "$UPLOAD/edits/$EDIT/bundles?uploadType=media"

# 3. release it on a test track, with the release notes
curl -s -X PUT -H "Authorization: Bearer $TOKEN" -H "Content-Type: application/json" \
  -d '{"track":"alpha","releases":[{"name":"25 (0.25-beta)","versionCodes":["25"],"status":"completed",
       "releaseNotes":[{"language":"it-IT","text":"..."},
                       {"language":"en-US","text":"..."}]}]}' \
  "$API/edits/$EDIT/tracks/alpha"

# 4. commit (or DELETE the edit to abort). Keep the braces: zsh reads $EDIT:c as a modifier
curl -s -X POST -H "Authorization: Bearer $TOKEN" "$API/edits/${EDIT}:commit"
```

The testers' closed test ("Test chiuso Alpha") is the `alpha` track. `internal`
still holds version 16 and `beta` is empty: a release there reaches nobody.
To see what each track holds, open an edit, `GET $API/edits/$EDIT/tracks`, then
DELETE the edit.

## When the listing is public

Add the **Write a review on Google Play** row under **About → Support the project**.
Open the [public store listing](https://play.google.com/store/apps/details?id=org.amicoscript) on tap.
Keep the row out of pre-launch builds and do not prompt for a review automatically.

## fastlane equivalent

`fastlane supply` wraps the same flow. Point it at the key:

```bash
fastlane supply --aab app-release.aab --track alpha --release_status completed \
  --json_key ~/.config/google-play/amicoscript-publisher.json \
  --package_name org.amicoscript
```

## Checklist before any upload

- Simone said yes to this upload (see AGENTS.md, Commits).
- CHANGELOG and what's-new updated, release notes in Italian and English.
- The commit step is the release: everything before it is reversible.
