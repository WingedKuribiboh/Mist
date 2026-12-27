#!/system/bin/sh
# One module's worth of boot-time work, folded in from what used to be three separate ones
# (mist_bootanim, mist_theme, screen_fade had none of its own) plus Mist's own self-check.
MODDIR=${0%/*}

# ---- Mist boot animation: light the stick LEDs in the accent colour while still booting.
sh "$MODDIR/lights.sh" 2>"$MODDIR/lights.err" &

until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 5; done

# ---- Mist theme: Android's own dark navy/blue look, synced from Mist's accent and OLED setting.
# Android's own wallpaper-colour overlays (com.android.systemui:accent and :neutral) sit above any
# overlay in /product, so they are switched off; the static Mist overlay underneath then shows
# through. SystemUI turns them back on when the wallpaper or theme setting changes, so a background
# loop below watches for that and switches them off again.
sleep 10
ACCENT=com.android.systemui:accent
NEUTRAL=com.android.systemui:neutral
SEED='{"android.theme.customization.system_palette":"66C0F4","android.theme.customization.accent_color":"66C0F4","android.theme.customization.color_source":"preset","android.theme.customization.color_index":"1","android.theme.customization.theme_style":"TONAL_SPOT"}'

# Fallback seed: if SystemUI's overlays ever come back, they are Mist blue rather than the wallpaper's.
cur=$(settings get secure theme_customization_overlay_packages)
case "$cur" in
    *'"system_palette":"66C0F4"'*) ;;
    *) settings put secure theme_customization_overlay_packages "$SEED" ;;
esac
# Android's own night mode is kept in step with Mist's Light/Dark setting instead, by the sync
# loop below (theme-sync.sh), rather than forced on here.

off() {
    list=$(cmd overlay list --user 0)
    for o in $ACCENT $NEUTRAL; do
        case "$list" in
            *"[x] $o"*) cmd overlay disable --user 0 "$o" ;;
        esac
    done
}
off
# Version 1 made one overlay per colour (com.android.shell:mist_*). Turn those off once.
old=$(cmd overlay list --user 0 | grep -o '\[x\] com.android.shell:mist_[a-z0-9_]*' | cut -c5-)
for o in $old; do cmd overlay disable --user 0 "$o" </dev/null; done
rm -f "$MODDIR/applied"
(
    while true; do
        # y: a file was moved into the folder. The overlay list is rewritten that way (overlays.xml).
        inotifyd "$MODDIR/changed.sh" /data/system:y
        sleep 5
    done
) &

# ---- Both sync loops: Mist's accent and OLED setting into the boot animation colours (the next
#      boot's) and into the live theme overlay (this one's), each watching the same settings file.
DIR=/data/data/com.mist.launcher/shared_prefs
(
    while true; do
        # The folder is only readable after the first unlock.
        if [ -d "$DIR" ]; then
            sh "$MODDIR/bootanim-sync.sh"
            # w: a file was written and closed, y: a file was renamed into the folder. The w is
            # doubled on purpose: the Flip 2's toybox 0.8.6 drops the first mask letter.
            inotifyd "$MODDIR/bootanim-sync.sh" "$DIR:wwy"
        fi
        sleep 30
    done
) &
(
    while true; do
        if [ -d "$DIR" ]; then
            sh "$MODDIR/theme-sync.sh"
            inotifyd "$MODDIR/theme-sync.sh" "$DIR:wwy"
        fi
        sleep 30
    done
) &

# ---- Mist system module's own self-check: if SystemUI never bound to Mist's recents hook,
#      disable the module and reboot.
rm -f "$MODDIR/tries"
# Mist draws the banner for new notifications, so it must be allowed to read them.
appops set com.mist.launcher SYSTEM_ALERT_WINDOW allow
cmd notification allow_listener com.mist.launcher/com.mist.launcher.sidepanel.NotesService
sleep 120
if ! dumpsys activity services com.mist.launcher | grep -q recents.GestureService; then
    log -t MistRecents "no connection from SystemUI: disabling the module"
    touch "$MODDIR/disable"
    reboot
fi
