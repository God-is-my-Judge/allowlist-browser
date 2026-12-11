#!/usr/bin/env bash
# Makes the public edition's signing key, once. Run it yourself: it asks for the key's
# password, which isn't stored anywhere; tools/sign-release.sh asks for it for each build.
#
#   allowlist-browser/tools/make-release-key.sh
#
# Writes ~/.allowlist-release/ (readable only by you):
#   allowlist-release.p12     the key (PKCS #12)
#   signing.properties        where the key is and its alias, for the build
#
# BACK THIS FOLDER UP (for example to an encrypted USB drive, or the files into a password
# manager). Every update of the public app must be signed with this same key: lose it and
# people can't update, only reinstall. Never put it in a repository.
#
# The certificate's name is "God-is-my-Judge": it's readable by anyone who has the app, so it
# holds no personal details.
set -euo pipefail
DIR="$HOME/.allowlist-release"
KEY="$DIR/allowlist-release.p12"
JAVA_HOME="${JAVA_HOME_ANDROID:-$HOME/Android/jdk-21}"
KEYTOOL="$JAVA_HOME/bin/keytool"

if [ -e "$KEY" ]; then
  echo "A key already exists at $KEY. Not making another (it would replace the app's identity)."
  exit 1
fi
mkdir -p "$DIR" && chmod 700 "$DIR"

while :; do
  read -r -s -p "Choose a password for the key (12+ characters): " P1; echo
  read -r -s -p "Type it again: " P2; echo
  if [ "$P1" != "$P2" ]; then echo "They don't match. Try again."; continue; fi
  if [ "${#P1}" -lt 12 ]; then echo "Too short. Use at least 12 characters."; continue; fi
  break
done

[ -x "$KEYTOOL" ] || { echo "No keytool at $KEYTOOL (set JAVA_HOME_ANDROID)."; exit 1; }
export P1
if ! "$KEYTOOL" -genkeypair -keystore "$KEY" -storetype PKCS12 -storepass:env P1 -keypass:env P1 \
     -alias allowlist -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=God-is-my-Judge" \
   || [ ! -s "$KEY" ]; then
  rm -f "$KEY"; echo "The key wasn't made; nothing was written."; exit 1
fi

umask 077
# Only where the key is: the password is typed for each signed build (tools/sign-release.sh).
printf 'storeFile=%s\nkeyAlias=allowlist\n' "$KEY" > "$DIR/signing.properties"
chmod 600 "$KEY" "$DIR/signing.properties"

echo
echo "Done. The key is in $DIR."
echo "Its fingerprint (safe to share; app stores and Obtainium use it to check updates):"
"$KEYTOOL" -list -keystore "$KEY" -storetype PKCS12 -storepass:env P1 -alias allowlist 2>/dev/null | grep -i "SHA-256\|SHA256" || true
unset P1 P2
echo
echo "Write the password down and keep it apart from the key: you type it for every signed build."
echo "Now back up $DIR somewhere safe and offline."
