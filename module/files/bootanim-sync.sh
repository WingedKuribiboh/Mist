#!/system/bin/sh
# Copy Mist's accent colours into persist.bootanim.color1..4 for the next boot.
#   sync.sh                 sync now
#   sync.sh EVENT DIR FILE  called by inotifyd
# DRY_RUN=1 prints the values instead of setting them.
PREFS=/data/data/com.mist.launcher/shared_prefs/mist_overlay.xml

[ -n "$3" ] && [ "$3" != mist_overlay.xml ] && exit 0
# Only trust a complete file.
grep -qE '</map>|<map */>' "$PREFS" 2>/dev/null || exit 0

read_int() {
    sed -n "s/.*<int name=\"$1\" value=\"\(-\{0,1\}[0-9]\{1,\}\)\" *\/>.*/\1/p" "$PREFS" | head -n 1
}
put() {
    if [ -n "$DRY_RUN" ]; then echo "$1=$2"
    elif [ "$(getprop "$1")" != "$2" ]; then setprop "$1" "$2"
    fi
}

accent=$(read_int accent)
deep=$(read_int accentDeep)
put persist.bootanim.color1 "${accent:--10043148}"  # accent, default #66C0F4
put persist.bootanim.color2 "${deep:--15032321}"    # accentDeep, default #1A9FFF
put persist.bootanim.color3 -1                      # white
put persist.bootanim.color4 -16777216               # black, unused
