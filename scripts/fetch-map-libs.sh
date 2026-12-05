#!/bin/sh
# The prebuilt binaries the map feature has no Maven artifact for. Run once from the repo root before the first build.
set -e
base=https://github.com/PimpinPumpkin/Vela/releases/download
mkdir -p app/libs
curl -fsSL -o app/libs/cronet-155.0.8059.16.aar "$base/cronet-runtime/cronet-155.0.8059.16.aar"
for f in osmand-java.jar osmand-shared-jvm.jar gnu-trove-osmand.jar; do
    curl -fsSL -o "app/libs/$f" "$base/obf-runtime/$f"
done
curl -fsSL -o app/libs/kxml2-android.jar "$base/obf-runtime/kxml2-vela.jar"
# nmax-patches bundle for the in-app patcher (core/patcher); the build also fetches it when `nmaxPatches` changes.
patches=$(sed -n 's/^nmaxPatches=//p' gradle.properties)
# a private repo: needs `gh auth login`
gh release download "v$patches" --repo lamphung-phuc/nmax-patches --pattern "patches-$patches.mpp" --output app/libs/nmax-patches.jar --clobber
