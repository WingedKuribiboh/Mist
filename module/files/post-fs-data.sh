#!/system/bin/sh
# Counts boots that never finished; the second one in a row turns the module off.
MODDIR=${0%/*}
tries=$(cat "$MODDIR/tries" 2>/dev/null || echo 0)
if [ "$tries" -ge 2 ]; then
    touch "$MODDIR/disable"
    rm -f "$MODDIR/tries"
else
    echo $((tries + 1)) > "$MODDIR/tries"
fi
