#!/system/bin/sh
# Shared by the signed APK controller (--library) and the optional AntiGem module.
# Never start guests, signal a process, change SELinux or write Android settings.
set -eu
PATH=/system/bin:/system/xbin
export PATH
umask 077
parent=/data/local/antigem
base=$parent/droidspaces
files='droidspaces busybox rootfs_jail.sh post_extract_fixes.sh validate_rootfs.sh sparsemgr.sh service.sh module.prop'

safe_dir() {
    [ -d "$1" ] && [ ! -L "$1" ] && [ "$(readlink -f "$1")" = "$1" ] || return 1
    case "$(stat -c '%u:%a' "$1")" in
        0:700|0:710|0:750|0:755|0:711|0:751) return 0 ;;
        *) return 1 ;;
    esac
}

owned_tree() {
    safe_dir "$parent" && safe_dir "$base" && safe_dir "$base/releases" &&
        safe_dir "$base/Containers" &&
        [ -f "$base/.antigem-engine" ] && [ ! -L "$base/.antigem-engine" ] &&
        [ "$(cat "$base/.antigem-engine")" = antigem-v1 ]
}

valid_id() {
    case "$1" in *[!0-9a-f]*) return 1 ;; esac
    [ "${#1}" = 64 ]
}

# The APK authenticates the manifest on staging. Only root can publish or
# select a release. On later boots verify the same files against its directory ID.
verify() (
    valid_id "$2" && safe_dir "$1" && cd "$1" || exit 1
    for name in SHA256SUMS $files; do
        [ -f "$name" ] && [ ! -L "$name" ] || exit 1
    done
    sum=$(sha256sum SHA256SUMS) || exit 1
    [ "${sum%% *}" = "$2" ] || exit 1
    # Require exactly the eight expected basenames, each once, before sha256sum -c.
    names=" $files "
    while read -r hash file; do
        valid_id "$hash" || exit 1
        case "$file" in ''|*[!a-z0-9_.]*) exit 1 ;; esac
        case "$names" in
            *" $file "*) names="${names%%" $file "*} ${names#*" $file "}" ;;
            *) exit 1 ;;
        esac
    done < SHA256SUMS
    [ "$names" = ' ' ] && [ -x ./droidspaces ] && [ -x ./busybox ] &&
        sha256sum -c SHA256SUMS >/dev/null
)

active_id() (
    [ -L "$base/bin" ] || exit 1
    path=$(readlink "$base/bin") || exit 1
    case "$path" in releases/*) id=${path#releases/} ;; *) exit 1 ;; esac
    valid_id "$id" && printf '%s\n' "$id"
)

# Only a pointer belonging to this exact active release can authorize a switch.
reference() (
    file=$base/.$1
    [ -f "$file" ] && [ ! -L "$file" ] || exit 1
    read -r from to extra < "$file" || exit 1
    [ -z "$extra" ] && [ "$from" = "$2" ] && [ "$to" != "$2" ] &&
        valid_id "$to" && printf '%s\n' "$to"
)

# Always use a verified BusyBox. Android mv can follow a directory symlink.
write_state() (
    tmp=$(mktemp "$base/.state.XXXXXX") || exit 1
    trap 'rm -f "$tmp"' EXIT
    printf '%s\n' "$2" > "$tmp" && "$base/bin/busybox" mv -Tf "$tmp" "$base/.$1"
)

lock_guests() {
    exec 8<"$base/Containers"
    # Android mksh marks exec-opened descriptors close-on-exec. Duplicate the
    # same open file description onto stdin, keeping fd 8 locked in the shell.
    flock -n 0 <&8 && [ "$base/Containers" -ef /proc/self/fd/8 ]
}

idle() (
    # A failed command or a partial/malformed reply must never count as idle.
    reply=$(timeout 8 "$1/droidspaces" --json show 8<&-) || exit 1
    case "$reply" in *'
'*) exit 1 ;; esac
    printf '%s\n' "$reply" | grep -Eq '^\{"total":[0-9]+,("ram_total_kb":[0-9]+,)?"running":\[\]\}$'
)

own_daemon() (
    pidfile=$base/droidspacesd.pid
    [ -f "$pidfile" ] && [ ! -L "$pidfile" ] || exit 1
    pid=$(cat "$pidfile") || exit 1
    case "$pid" in ''|0|1|*[!0-9]*) exit 1 ;; esac
    [ "$1/droidspaces" -ef "/proc/$pid/exe" ] &&
        [ "$("$1/droidspaces" mode)" = daemon ]
)

healthy_daemon() (
    own_daemon "$1" || exit 1
    reply=$(timeout 4 "$1/droidspaces" --json show 8<&-) || exit 1
    case "$reply" in *'
'*) exit 1 ;; esac
    printf '%s\n' "$reply" | grep -Eq '^\{"total":[0-9]+,("ram_total_kb":[0-9]+,)?"running":\[.*\]\}$'
)

# Called only under the guest-directory lock with both packages verified.
activate() (
    old=$1
    new=$2
    [ "$(active_id)" = "$old" ] || exit 1
    bb=$base/bin/busybox
    link=$base/.bin.$$
    ln -s "releases/$new" "$link" || exit 1
    trap 'rm -f "$link"' EXIT
    write_state previous "$new $old" && "$bb" mv -Tf "$link" "$base/bin"
)

record_boot() {
    boot=$(cat /proc/sys/kernel/random/boot_id) || return 1
    write_state boot-status "$boot $current $1 $(date +%s)"
}

boot_engine() {
    owned_tree && lock_guests || exit 1
    current=$(active_id) || exit 1
    verify "$base/releases/$current" "$current" || exit 1
    result=ready
    mode=$("$base/bin/droidspaces" mode) || exit 1
    if [ "$mode" = daemon ]; then
        own_daemon "$base/bin" || { record_boot conflict; exit 1; }
        healthy_daemon "$base/bin" || { record_boot failed; exit 1; }
        record_boot ready
        return
    fi
    [ "$mode" = direct ] || exit 1
    if [ -e "$base/.pending" ] || [ -L "$base/.pending" ]; then
        if next=$(reference pending "$current") && verify "$base/releases/$next" "$next" &&
            [ "$("$base/releases/$next/droidspaces" --version)" = v7.6.0 ] &&
            idle "$base/bin" && activate "$current" "$next"; then
            current=$next
            rm -f "$base/.pending"
        else
            # Keep the verified active release. Never run files from a failed update.
            result=deferred
        fi
    fi
    record_boot starting
    "$base/bin/droidspaces" daemon 8<&- </dev/null >/dev/null 2>&1 || { record_boot failed; exit 1; }
    tries=0
    while [ "$tries" -lt 12 ]; do
        if healthy_daemon "$base/bin"; then
            record_boot "$result"
            return
        fi
        tries=$((tries+1))
        sleep 1
    done
    record_boot failed
    exit 1
}

if [ "${1-}" != --library ]; then boot_engine; fi
