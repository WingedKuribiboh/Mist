#!/system/bin/sh
# Light the stick LEDs in Mist's accent while Android boots. The Retroid settings service
# applies your own stick colour once boot completes.
#   lights.sh        light until boot completes (started from service.sh)
#   DRY_RUN=1        print what would be written instead
L=/sys/class/sn3112l/led
R=/sys/class/sn3112r/led
SETTINGS=/data/system/users/0/settings_system.xml

XML=$(abx2xml "$SETTINGS" - 2>/dev/null || cat "$SETTINGS" 2>/dev/null)
setting() {
    echo "$XML" | sed -n "s/.*name=\"$1\" value=\"\([^\"]*\)\".*/\1/p" | head -n 1
}

# Respect the Retroid settings: per-stick on/off ("1,1") and LED brightness.
enabled=$(setting joystick_light_enabled)
enabled=${enabled:-1,1}
left=${enabled%,*}
right=${enabled#*,}
level=$(setting led_light_brightness_percent)
level=${level:-1.0}

accent=$(resetprop -p persist.bootanim.color1 2>/dev/null)
hex=$(printf '%06X' $(( ${accent:--10043148} & 16777215 )))
# The accent is sent as it is; colour correction belongs in Mist.

# The driver takes "1-R:G:B".
value=$(awk -v r=$((0x${hex%????})) -v g=$((0x$(echo $hex | cut -c3-4))) -v b=$((0x${hex#????})) \
    -v f="$level" 'BEGIN { printf "1-%d:%d:%d", int(r * f), int(g * f), int(b * f) }')

note() {
    log -t MistBoot "$1"
    echo "$(cut -d' ' -f1 /proc/uptime) $1" >> "${0%/*}/lights.log"
}
put() {
    if [ -n "$DRY_RUN" ]; then echo "$2 > $1"
    elif [ -w "$1" ]; then echo "$2" > "$1"
    fi
}

if [ -n "$DRY_RUN" ]; then
    put $L/enable "$left"; put $R/enable "$right"
    put $L/brightness "$value"; put $R/brightness "$value"
    exit 0
fi

echo "boot $(date)" > "${0%/*}/lights.log"
note "started, value $value"
i=0
on=
# Repeat in case something resets the LEDs mid-boot; give up after two minutes.
while [ "$(getprop sys.boot_completed)" != 1 ] && [ $i -lt 120 ]; do
    if [ -w $L/brightness ] && [ -w $R/brightness ]; then
        [ -z "$on" ] && { put $L/enable "$left"; put $R/enable "$right"; on=1; note "stick lights on: $value, enabled $enabled"; }
        [ "$left" = 1 ] && put $L/brightness "$value"
        [ "$right" = 1 ] && put $R/brightness "$value"
    fi
    sleep 1
    i=$((i + 1))
done
note "stick lights handed back after ${i}s"
