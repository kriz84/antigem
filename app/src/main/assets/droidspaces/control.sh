#!/system/bin/sh
# The signed APK loads service.sh --library first, then supplies positional arguments.
set -eu
modules=/data/adb/modules
module=$modules/antigem_droidspaces
action=$1
digest=$2
source_dir=$3
projects=$4
owner=$5
expected=${6-}
destination=${7-}
valid_id "$digest" || exit 46
package=$base/releases/$digest
stage=
cleanup() {
    if [ -n "$stage" ]; then rm -rf "$stage"; fi
}
trap cleanup EXIT
trap 'exit 1' INT TERM HUP

installed() {
    [ -e "$base" ] || [ -L "$base" ] || exit 44
    owned_tree || exit 46
    [ -L "$base/bin" ] || exit 44
    current=$(active_id) || exit 46
    release=$base/releases/$current
    verify "$release" "$current" || exit 46
    [ "$("$release/droidspaces" --version)" = v7.6.0 ] || exit 47
}

prepare() {
    if [ ! -e "$package" ]; then
        stage=$(mktemp -d "$base/releases/.stage.XXXXXX")
        for name in SHA256SUMS $files; do
            [ -f "$source_dir/$name" ] && [ ! -L "$source_dir/$name" ] || exit 46
            dd if="$source_dir/$name" of="$stage/$name" bs=65536 count=64 2>/dev/null
        done
        chmod 700 "$stage/busybox" "$stage/droidspaces"
        verify "$stage" "$digest" || exit 46
        [ "$("$stage/droidspaces" --version)" = v7.6.0 ] || exit 46
        "$stage/busybox" --list | grep -qx idshift || exit 46
        "$stage/busybox" mv -T "$stage" "$package"
        stage=
    fi
    verify "$package" "$digest" || exit 46
}

# These are the two fixed files shipped with AntiGem module 1.0.
matches() (
    sum=$(sha256sum "$1") || exit 1
    [ "${sum%% *}" = "$2" ]
)

module_state() {
    if [ ! -e "$modules" ]; then echo unavailable
    elif ! safe_dir "$modules" || [ -L "$module" ]; then echo conflict
    elif [ ! -e "$module" ]; then echo absent
    elif ! safe_dir "$module" || [ -L "$module/module.prop" ] || [ -L "$module/service.sh" ] ||
        [ ! -f "$module/module.prop" ] || [ ! -f "$module/service.sh" ]; then echo conflict
    elif [ -e "$module/disable" ] || [ -L "$module/disable" ] ||
        [ -e "$module/remove" ] || [ -L "$module/remove" ]; then echo disabled
    elif matches "$module/service.sh" "$boot_hash" && matches "$module/module.prop" "$prop_hash"; then echo installed
    elif matches "$module/module.prop" d0acf0fb3568fef2e778676912195183955e168506964aa70527be9bcc8849a4 &&
        { matches "$module/service.sh" d8aef39a4e1f5b6f179a7acd37dfea52925f8bfd161fba1cde8c9b8bd586d95a ||
          matches "$module/service.sh" "$boot_hash"; }; then echo legacy
    else echo conflict
    fi
}

install_module() {
    state=$(module_state)
    case "$state" in absent|legacy) ;; installed) return 0 ;; *) exit 46 ;; esac
    verify "$package" "$digest" || exit 46
    stage=$(mktemp -d "$modules/.antigem.XXXXXX")
    cp "$package/module.prop" "$package/service.sh" "$stage/"
    chmod 644 "$stage/module.prop"
    chmod 755 "$stage/service.sh" "$stage"
    [ "$(module_state)" = "$state" ] || exit 45
    if [ "$state" = absent ]; then
        "$package/busybox" mv -T "$stage" "$module"
    else
        # The old metadata plus the verified new script is resumable after a power loss.
        "$package/busybox" mv -Tf "$stage/service.sh" "$module/service.sh"
        "$package/busybox" mv -Tf "$stage/module.prop" "$module/module.prop"
        rmdir "$stage"
    fi
    stage=
    [ "$(module_state)" = installed ] || exit 46
}

# All mutations use the same lock as guest starts, imports and config changes.
change_release() {
    [ "$current" != "$target" ] || return 0
    [ ! -e "$base/.pending" ] && [ ! -L "$base/.pending" ] || exit 48
    mode=$("$release/droidspaces" mode) || exit 48
    # Consent to a direct change does not authorize installing a boot module.
    [ "$action" = deploy ] || [ "$mode" = "$reviewed_mode" ] || exit 45
    idle "$release" || exit 48
    case "$mode" in
        direct)
            [ "$("$base/releases/$target/droidspaces" mode)" = direct ] || exit 48
            activate "$current" "$target" || exit 46 ;;
        daemon)
            # A normal deployment never opts the user into a boot operation.
            [ "$action" != deploy ] && own_daemon "$release" || exit 48
            case "$(module_state)" in
                installed) ;;
                legacy) [ "$action" = update ] || exit 48; install_module ;;
                *) exit 48 ;;
            esac
            own_daemon "$release" && idle "$release" || exit 48
            write_state pending "$current $target" || exit 46 ;;
        *) exit 48 ;;
    esac
}

if [ "$action" = deploy ]; then
    if [ ! -e "$parent" ]; then mkdir -m 755 "$parent"; fi
    safe_dir "$parent" || exit 46
    if [ ! -e "$base" ]; then
        mkdir "$base"
        mkdir "$base/releases" "$base/Containers"
        echo antigem-v1 > "$base/.antigem-engine"
    fi
fi
case "$action" in
    deploy|module|update|rollback|cancel)
        [ -e "$base" ] || exit 44
        owned_tree || exit 46
        lock_guests || exit 48 ;;
    status|inspect|probe) ;;
    *) exit 46 ;;
esac
# The controller receives the two hashes directly from the signed manifest.
boot_hash=${8-}
prop_hash=${9-}
reviewed_mode=${10-}
valid_id "$boot_hash" && valid_id "$prop_hash" || exit 46
if [ "$action" = deploy ]; then
    prepare
    if [ -L "$base/bin" ]; then
        installed
        target=$digest
        change_release
    else
        [ ! -e "$base/bin" ] || exit 46
        ln -s "releases/$digest" "$base/bin" || exit 46
    fi
fi
installed
case "$action" in
    update|rollback|cancel)
        [ "$current" = "$expected" ] || exit 45
        case "$action" in
            update)
                [ "$destination" = "$digest" ] || exit 45
                prepare
                target=$digest
                change_release ;;
            rollback)
                target=$(reference previous "$current") || exit 45
                [ "$target" = "$destination" ] || exit 45
                verify "$base/releases/$target" "$target" || exit 46
                [ "$("$base/releases/$target/droidspaces" --version)" = v7.6.0 ] || exit 46
                change_release ;;
            cancel)
                [ "$(reference pending "$current")" = "$destination" ] || exit 45
                rm -f "$base/.pending" ;;
        esac
        installed ;;
    status|module)
        [ "$current" = "$digest" ] && [ ! -e "$base/.pending" ] && [ ! -L "$base/.pending" ] || exit 47 ;;
esac
if [ "$action" = module ]; then
    case "$(module_state)" in absent|legacy) install_module ;; *) exit 46 ;; esac
fi
echo v7.6.0
mode=$("$release/droidspaces" mode)
if [ "$mode" = daemon ]; then own_daemon "$release" || exit 46; fi
echo "$mode"
module_state
if [ -n "$projects" ] && [ -d "$projects" ] && [ "$(readlink -f "$projects")" = "$projects" ] &&
    [ "$(stat -c %u "$projects")" = "$owner" ]; then echo projects
else echo unavailable
fi
if [ "$action" = probe ] || [ "$action" = deploy ]; then
    report=$("$release/droidspaces" --json check)
    if grep -q ' - cgroup2 ' /proc/self/mountinfo; then
        printf '%s\n' "$report"
    else
        printf '%s\n' "$report" | sed 's/"cgroup2":1/"cgroup2":0/'
    fi
fi
if [ "$action" != status ]; then
    previous=$(reference previous "$current" || echo -)
    pending=$(reference pending "$current" || echo -)
    boot=none
    when=0
    if [ -f "$base/.boot-status" ] && [ ! -L "$base/.boot-status" ] &&
        read -r session used result epoch extra < "$base/.boot-status" &&
        [ "$session" = "$(cat /proc/sys/kernel/random/boot_id)" ] && [ "$used" = "$current" ]; then
        boot=$result
        when=$epoch
    fi
    printf 'release %s %s %s %s %s\n' "$current" "$previous" "$pending" "$boot" "$when"
fi
