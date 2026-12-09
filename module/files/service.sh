#!/system/bin/sh
# If the phone is up but SystemUI never connected to Mist, turn the module off and restart.
MODDIR=${0%/*}
until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done
rm -f "$MODDIR/tries"
sleep 120
if ! dumpsys activity services com.mist.launcher | grep -q recents.GestureService; then
    log -t MistRecents "no connection from SystemUI: disabling the module"
    touch "$MODDIR/disable"
    reboot
fi
