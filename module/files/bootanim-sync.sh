#!/system/bin/sh
# Pick the boot animation that matches Mist's current accent colour, for the next boot.
#   sync.sh                 sync now
#   sync.sh EVENT DIR FILE  called by inotifyd
# DRY_RUN=1 prints what it would apply and changes nothing.
MODDIR=${0%/*}
PREFS=${PREFS:-/data/data/com.mist.launcher/shared_prefs/mist_overlay.xml}
STATE=$MODDIR/bootanim-applied
LOCK=$MODDIR/bootanim-lock
DEST=$MODDIR/system/product/media/bootanimation.zip

[ -n "$3" ] && [ "$3" != mist_overlay.xml ] && exit 0
# Only trust a complete file.
grep -qE '</map>|<map */>' "$PREFS" 2>/dev/null || exit 0
if [ -z "$DRY_RUN" ]; then
    # One run at a time, same pattern as theme-sync.sh.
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

accent=$(read_int accent); accent=${accent:--10043148}   # default #66C0F4
light=$(hex "$accent")
old=$(cat "$STATE" 2>/dev/null)
[ "$old" = "$light" ] && exit 0
src=$MODDIR/bootanim/c$light.zip
# An accent that is not one of Mist's own presets (so no matching animation was baked) is left as it is.
[ -f "$src" ] || exit 0
if [ -n "$DRY_RUN" ]; then echo "install $src"; exit 0; fi
cp "$src" "$DEST" && echo "$light" > "$STATE"
