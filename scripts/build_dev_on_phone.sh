#!/usr/bin/env bash
# Build the ARM64 AntiGem Dev APK in the active Ubuntu environment. Never install it.
set -euo pipefail
cd "$(dirname "$(realpath "$0")")/.."
fail() { echo "$*" >&2; exit 1; }

usage="Usage: $0 [--offline] [--rebuild-extras]"
offline=()
rebuild=false
for arg in "$@"; do
    case "$arg" in
        --offline) offline=(--offline); export GOPROXY=off ;;
        --rebuild-extras) rebuild=true ;;
        --help|-h) echo "$usage"; exit 0 ;;
        *) fail "$usage" ;;
    esac
done
[[ $(uname -sm) == 'Linux aarch64' ]] || fail 'Use an ARM64 Linux environment on the phone.'
command -v adev >/dev/null || fail 'Install the AntiGem Android launcher in this Ubuntu first.'

base=$(realpath -m "${ANTIGEM_BUILD_ASSETS:-$HOME/.local/share/antigem-build}")
setup=${ANTIGEM_ANDROID_SCRIPTS:-$PWD/../antigem_plugins/android-dev/skills/android-dev/scripts}
german=${ANTIGEM_GERMAN_PACK:-$PWD/../antigem_languages/languages/de/de.json}
[[ -s $setup/files.json && -s $german ]] || fail "Check the setup scripts in $setup and the language pack at $german."
export ADEV_JAVA_VERSION=21 GOTOOLCHAIN=local GOMAXPROCS=2
export JAVA_OPTS="-XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 -Xmx100m"
gradle=(nice -n 8 adev ./gradlew "${offline[@]}" --no-daemon --no-watch-fs --no-configuration-cache
    --max-workers=1 --console=plain -Pandroid.builder.sdkDownload=false -Dorg.gradle.java.installations.auto-download=false)

# Only activate a new set after both APKs, the terminal package and the engine pass verification.
if $rebuild; then
    server=$(realpath ../termux-x11)
    [[ -x $server/gradlew ]] || fail 'Check out the AntiGem X11 fork next to this project.'
    [[ ! -e $base/current || -L $base/current ]] || fail "Expected a symlink at $base/current"
    mkdir -p "$base"
    assets=$(mktemp -d "$base/inputs.XXXXXXXX")
    (
        if (( ${#offline[@]} )); then export GIT_ALLOW_PROTOCOL=file; fi
        if [[ -d $base/busybox.git ]]; then export BUSYBOX_SOURCE=${BUSYBOX_SOURCE:-$base/busybox.git}; fi
        nice -n 9 bash scripts/droidspaces/build.sh "$assets/droidspaces"
    )
    (
        cd "$server"
        export CMAKE_BUILD_PARALLEL_LEVEL=2
        "${gradle[@]}" "-Dorg.gradle.jvmargs=-Xmx1536m -XX:ActiveProcessorCount=2 -XX:TieredStopAtLevel=1 -XX:+UseSerialGC -Dfile.encoding=UTF-8" \
            -Px11DevArm64=true -Px11DevCommand=true :lorie-app:assembleSharedUidDebug :shell-loader:buildCompanionPackage
        debs=(shell-loader/build/outputs/companion/antigem-termux-x11-dev-*-all.deb)
        [[ ${#debs[@]} == 1 && -s ${debs[0]} ]] || fail 'Expected exactly one X11 command package.'
        mkdir "$assets/x11"
        cp lorie-app/build/outputs/apk/sharedUid/debug/termux-x11-universal-sharedUid-debug.apk "$assets/x11/termux-x11-dev.apk"
        cp "${debs[0]}" "$assets/x11/antigem-termux-x11-dev.deb"
        cd "$assets/x11"
        sha256sum termux-x11-dev.apk antigem-termux-x11-dev.deb > SHA256SUMS
    )
else
    assets=$(realpath -e "$base/current") || fail 'Prepare the companion files with --rebuild-extras first.'
fi

engine="$assets/droidspaces"
x11="$assets/x11"
for input in "$engine/sources.txt" "$engine/SHA256SUMS" \
    "$x11/SHA256SUMS" "$x11/termux-x11-dev.apk" "$x11/antigem-termux-x11-dev.deb"; do
    [[ -s $input ]] || fail "Missing AntiGem build input: $input"
done
for dir in "$engine" "$x11"; do (cd "$dir" && sha256sum --check --quiet SHA256SUMS); done
patch=$(sha256sum scripts/droidspaces/antigem.patch)
grep -Fq "scripts/droidspaces/antigem.patch (${patch%% *})" "$engine/sources.txt" ||
    fail 'Rebuild the Droidspaces assets for the current integration patch.'
for pin in revision busybox; do
    commit=$(sed -n "s/^$pin=//p" scripts/droidspaces/build.sh)
    [[ $commit =~ ^[0-9a-f]{40}$ ]] && grep -Fq "/tree/$commit" "$engine/sources.txt" ||
        fail "Rebuild the Droidspaces assets for the current $pin."
done
for file in module.prop service.sh; do
    cmp -s "scripts/droidspaces/$file" "$engine/$file" ||
        fail "Rebuild the Droidspaces assets for the current $file."
done

jvm="-Xms128m -Xmx3650m -XX:MaxNewSize=272m -XX:TieredStopAtLevel=1"
jvm+=" -XX:ReservedCodeCacheSize=220m -XX:MaxMetaspaceSize=600m -XX:ActiveProcessorCount=2"
# Let the first full collection after Kotlin return unused heap before dexing and packaging.
jvm+=" -XX:+UseSerialGC -XX:-ShrinkHeapInSteps -XX:SoftRefLRUPolicyMSPerMB=10 -XX:+ExitOnOutOfMemoryError -Dfile.encoding=UTF-8"
"${gradle[@]}" --build-cache "-Dorg.gradle.jvmargs=$jvm" -Pkotlin.compiler.execution.strategy=in-process \
    "-PandroidDevScriptsDir=$setup" "-PdroidspacesAssetsDir=$engine" "-PdevGermanPack=$german" \
    "-Px11DevApk=$x11/termux-x11-dev.apk" "-Px11DevDeb=$x11/antigem-termux-x11-dev.deb" \
    :app:assembleDebug

apk=app/build/outputs/apk/debug/antiGem-debug.apk
python3 -E scripts/tests/check_droidspaces_apk.py "$apk" "$engine"
adev python3 -E scripts/tests/test_x11_pair.py "$apk" "$x11/termux-x11-dev.apk" \
    "$x11/antigem-termux-x11-dev.deb"
if $rebuild; then
    ln -s "${assets##*/}" "$assets.link"
    mv -T "$assets.link" "$base/current"
    echo "Activated $assets"
fi
echo "Verified $PWD/$apk"
