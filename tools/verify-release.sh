#!/usr/bin/env bash
set -euo pipefail
read -r version version_name < release/version.txt
[[ "$version" =~ ^[0-9]{2}$ && "$version_name" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
sdk_tools="$ANDROID_HOME/build-tools/35.0.0"
if [[ ! -x "$sdk_tools/apksigner" ]]; then
  sdkmanager 'build-tools;35.0.0'
fi
mkdir -p dist
apk="dist/RakatCounter-$version.apk"
if [[ -f "release/$version.apk" ]]; then
  cp "release/$version.apk" "$apk"
else
  cat "release/$version/"*.b64 | base64 --decode > "$apk"
fi
badging=$("$sdk_tools/aapt" dump badging "$apk")
grep -F "package: name='ir.rakatcounter.app' versionCode='$((10#$version + 1))' versionName='$version_name'" <<< "$badging"
certificate=$(openssl x509 -in site/signing-certificate.pem -outform DER | sha256sum | cut -d' ' -f1)
verification=$("$sdk_tools/apksigner" verify --verbose --print-certs "$apk")
grep -Fx 'Verified using v2 scheme (APK Signature Scheme v2): true' <<< "$verification"
grep -Fx "Signer #1 certificate SHA-256 digest: $certificate" <<< "$verification"
printf 'SHA-256 گواهی: %s\n' "$certificate" > dist/signature.txt
cp site/signing-certificate.pem dist/
printf 'VERSION=%s\nVERSION_NAME=%s\n' "$version" "$version_name" >> "$GITHUB_ENV"
