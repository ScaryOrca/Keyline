# Releasing

Pushing a version tag makes GitHub build the signed APK and draft a release with
it. Nobody else sees the draft until it is published.

## Once: the signing key

Android only installs an update signed with the same key as the version it
replaces. If the key is lost, nobody can update without uninstalling first, which
erases what Keyline has learned. If it leaks, someone else can sign updates.

1. Create the key. It asks for a password; a long one from a password manager is
   best.

   ```sh
   keytool -genkeypair -keystore ~/keyline-release.p12 -storetype PKCS12 \
     -alias keyline -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Keyline"
   ```

2. Back up `keyline-release.p12` and its password, away from this computer. The
   key never goes in the repository.

3. On GitHub, under Settings > Secrets and variables > Actions, add two repository
   secrets:

   - `KEYSTORE_BASE64`: what `base64 -w0 ~/keyline-release.p12` prints
   - `KEYSTORE_PASSWORD`: the password

## Each release

1. Set `appVersion` in `app/build.gradle.kts`, commit and push. Skip this for the
   first release, which is the 0.1 already there.

2. Tag that commit with the same version, and push the tag:

   ```sh
   git tag v0.1
   git push origin v0.1
   ```

3. When the Release workflow is done, open the draft under Releases. Install its
   APK and try it: the release build is minified, so it isn't the same as a debug
   build.

4. Edit the notes and publish.

If the draft turns out to be broken, delete it and the tag (`git push --delete
origin v0.1` and `git tag -d v0.1`), fix the problem, and tag again. Once a
version is published, fix it with a new version instead.

A debug build is signed with another key, so going from one to a release means
uninstalling it. Export first, in the app, and import afterwards.
