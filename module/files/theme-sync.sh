#!/system/bin/sh
# Copy Mist's accent and theme (Light/Dark) setting into Android's system colours, and its Light/Dark
# choice into Android's own day/night mode, so the rest of the system (and other apps) follow it too.
#   sync.sh                 sync now
#   sync.sh EVENT DIR FILE  called by inotifyd
# DRY_RUN=1 prints what it would apply and changes nothing.
MODDIR=${0%/*}
PREFS=${PREFS:-/data/data/com.mist.launcher/shared_prefs/mist_overlay.xml}
STATE=$MODDIR/applied
LOCK=$MODDIR/lock

[ -n "$3" ] && [ "$3" != mist_overlay.xml ] && exit 0
# Only trust a complete file.
grep -qE '</map>|<map */>' "$PREFS" 2>/dev/null || exit 0
if [ -z "$DRY_RUN" ]; then
    # One run at a time. The holder re-reads the file before it lets go, so a change made meanwhile is not lost.
    # A lock whose owner has died (killed mid-run) is taken over.
    if ! mkdir "$LOCK" 2>/dev/null; then
        kill -0 "$(cat "$LOCK/pid" 2>/dev/null)" 2>/dev/null && exit 0
        rm -rf "$LOCK"; mkdir "$LOCK" 2>/dev/null || exit 0
    fi
    echo $$ > "$LOCK/pid"
    trap 'rm -rf "$LOCK"' EXIT
fi

read_int() {
    sed -n "s/.*<int name=\"$1\" value=\"\(-\{0,1\}[0-9]\{1,\}\)\" *\/>.*/\1/p" "$PREFS" | head -n 1
}
hex() { printf '%06X' $(($1 & 16777215)); }

while true; do
    accent=$(read_int accent); accent=${accent:--10043148}   # default #66C0F4
    grep -q '<boolean name="oled" value="true"' "$PREFS" && oled=oled || oled=normal
    light=$(hex "$accent")
    night=yes; [ "$oled" = normal ] && night=no
    old=$(cat "$STATE" 2>/dev/null)
    [ "$old" = "$light $oled" ] && break
    pkg=com.mist.theme.c${light}_$oled
    if [ -n "$DRY_RUN" ]; then echo "enable $pkg; uimode night $night"; break; fi
    # One switch: Android turns this overlay on and the other Mist ones off together, so the
    # screen refreshes once. An accent that is not one of Mist's presets has no overlay and is left as it was.
    cmd overlay enable-exclusive --user 0 --category "$pkg" </dev/null >/dev/null 2>&1 || break
    # Dark mode is Android's own night mode; Light mode turns it off, so other apps follow Mist's choice too.
    cmd uimode night "$night" </dev/null >/dev/null 2>&1
    echo "$light $oled" > "$STATE"
done
