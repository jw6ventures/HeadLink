# The app side of the emulator lab's settings script; the header of tools/emulator-lab.sh
# describes the run. It changes each display setting on the phone's own Settings tab while the
# dashboard projects, and checks that the report has the new value and no rebuilt encoder.
# tools/emulator-lab.sh then checks that the receiver was sent one video configuration. What
# each setting looks like is in the run's frames/.
#
# Sourced by that script's container, whose helpers it uses (tap_text, scroll_to, checked,
# fresh_report, fail, ...), and not run by itself. In a file of its own for the reason
# tools/emulator-lab-card.sh is.
# shellcheck shell=sh disable=SC2154

pick() { # the row's label, the choice it shows, the choice to make
    scroll_to "$1" || fail "no $1 on the Settings tab"
    tap_text "$2" || fail "$1 does not show $2"
    tap_text "$3" || fail "$1 does not offer $3"
}
press() { # a switch's label, whether it should be on after
    scroll_to "$1" || fail "no $1 on the Settings tab"
    tap_text "$1" || fail "$1 was not pressed"
    [ "$(checked "$1")" = "$2" ] || fail "$1 is $(checked "$1"), not $2"
}
now_reads() { # a file's name, then the fields the report must have
    file=/out/app-report-settings-$1.txt
    shift
    fresh_report > "$file"
    grep -qx "stage=PROJECTING" "$file" || fail "no longer projecting: $file"
    for want in projection_rebuilds=0 "$@"; do
        grep -Eq "(^| )$want( |\$)" "$file" \
            || fail "the report lacks $want: $(grep -oE "(^| )${want%%=*}=[^ ]*" "$file" | tr "\n" " ")"
    done
    log "settings: $*"
}

wait_for "route computed in" 120 || fail "no route to show distances of"
tap_text Settings last || fail "no Settings tab"
now_reads before map_on_left=true dashboard_speed_unit=mph dashboard_clock=24 dashboard_text=standard dashboard_marker=blue dashboard_adaptive_zoom=true \
    dashboard_day_night=auto dashboard_day_night_presses=0
pick "Speed unit" mph km/h
now_reads unit dashboard_speed_unit=km/h
pick Clock 24-hour 12-hour
now_reads clock dashboard_clock=12
press "Show speed limit" false
sleep 3
press "Show speed limit" true
sleep 3
pick "Over-limit margin" 10% 15%
press "Show lane guidance" false
sleep 3
press "Show lane guidance" true
pick "Map side" "map left" "map right"
now_reads side map_on_left=false
# The size in pixels is of the screen this run projects to, noted when it started.
pick "Minimum text size" "Standard · 100% · " "Large · 120% · "
now_reads text-large dashboard_text=large
sleep 3
pick "Minimum text size" "Large · 120% · " "Larger · 138% · "
now_reads text-larger dashboard_text=larger
sleep 3
pick "Car marker colour" blue red
now_reads marker dashboard_marker=red
pick Day/night automatic day
now_reads day dashboard_day_night=day dashboard_night=false dashboard_day_night_presses=0
pick Day/night day night
now_reads night dashboard_day_night=night dashboard_night=true dashboard_day_night_presses=0
pick "Under 20 mph" 17 14
now_reads level dashboard_adaptive_zoom_levels=14,16,15,14
press "Zoom with speed" false
now_reads zoom-off dashboard_adaptive_zoom=false
press "Zoom with speed" true
now_reads zoom-on dashboard_adaptive_zoom=true dashboard_adaptive_zoom_band_changes=0
shot settings-after
log "settings: every display setting changed while projecting"
