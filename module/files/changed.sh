#!/system/bin/sh
# inotifyd calls this as: event dir file. Only the overlay list matters.
[ "$3" = overlays.xml ] || exit 0
sleep 2
list=$(cmd overlay list --user 0)
for o in com.android.systemui:accent com.android.systemui:neutral; do
    case "$list" in
        *"[x] $o"*) cmd overlay disable --user 0 "$o" ;;
    esac
done
