# The app side of the emulator lab's card script, beside CARD_STEPS in
# tools/lab-receiver/receiver.cpp; the header of tools/emulator-lab.sh describes the run.
#
# Sourced by that script's container, whose helpers and variables it uses (report, wait_for,
# fail, queue, ...), and not run by itself. A file of its own because the rest goes in as one
# argument of sh -c, which Linux limits to 128 KiB.
# shellcheck shell=sh disable=SC2154

post() { # tag, text, then extras
    tag=$1
    text=$2
    shift 2
    adb shell am broadcast -n $labplayer/.MessageReceiver -a $labplayer.POST --es tag $tag \
        --es title "\"Sendermarker $tag\"" --es text "\"$text\"" "$@" > /dev/null || fail "post $tag"
}
wait_for "voice_parts=destinations:off,text:off,call:off,reply:on,media:off" 60 \
    || fail "Reply to messages by voice is not usable: $(report | grep "^voice_parts=")"
# The speech model the projection preloads.
sleep 10
post lab1 "Bodymarker short"
sleep 1
post lab2 "$(for n in $(seq 30); do printf "Bodymarker %s " "$n"; done)" --ez reply true
log "two notifications posted, the newer with a reply action"
wait_for "dashboard notification dismissed" 150 || fail "Dismiss was never pressed"
sleep 2
post lab1 "Bodymarker silent" --ez silent true
sleep 3
fresh_report > /out/app-report-silent.txt
grep -q "dashboard_notifications=1 " /out/app-report-silent.txt && grep -q "notifications_dismissed_returned=0" /out/app-report-silent.txt \
    || fail "a silent update brought the dismissed notification back: $(grep "dashboard_notifications=" /out/app-report-silent.txt)"
log "a silent update left the dismissed notification hidden"
post lab1 "Bodymarker again"
sleep 3
fresh_report > /out/app-report-returned.txt
grep -q "dashboard_notifications=2 " /out/app-report-returned.txt && grep -q "notifications_dismissed_returned=1" /out/app-report-returned.txt \
    || fail "an alerting update did not bring the dismissed notification back: $(grep "dashboard_notifications=" /out/app-report-returned.txt)"
log "an alerting update brought it back"
queue dictate-late
queue ans-yes
touch /out/card-go-reply
wait_for "dashboard notification reply pressed" 120 || fail "Reply was never pressed"
wait_for "voice: outcome " 120 || fail "the reply had no outcome: $(report | grep "voice" | tail -n 6 | tr "\n" ";")"
report | grep -q "voice: outcome replied" || fail "the reply ended as $(report | grep "voice: outcome")"
sleep 2
grep -Eq "reply to lab2 of [1-9][0-9]* characters" /out/lab-player-speech.txt \
    || fail "the lab player never got the reply: $(grep "reply" /out/lab-player-speech.txt)"
log "the reply went through the notification action"

chat() { # tag, then extras
    chat=$1
    shift
    post "$chat" "Bodymarker chat" --es group chats "$@"
}
tile_is() { # rows, dismissed ones come back, name, what went wrong
    sleep 3
    fresh_report > /out/app-report-$3.txt
    grep -q "dashboard_notifications=$1 " /out/app-report-$3.txt && grep -q "notifications_dismissed_returned=$2\$" /out/app-report-$3.txt \
        || fail "$4: $(grep "dashboard_notifications=" /out/app-report-$3.txt)"
}
for tag in lab1 lab2; do
    adb shell am broadcast -n $labplayer/.MessageReceiver -a $labplayer.CANCEL --es tag $tag > /dev/null || fail "cancel $tag"
done
chat lab0 --ez summary true
chat lab3
chat lab4
tile_is 2 1 grouped "the two grouped conversations are not the rows"
touch /out/card-go-grouped
for _ in $(seq 60); do
    [ "$(report | grep -c "dashboard notification dismissed")" -ge 3 ] && break
    sleep 1
done
sleep 2
chat lab3
tile_is 0 1 grouped-silent "an update no summary alerted for brought its conversation back"
log "a grouped update with no alerting summary left both hidden"
chat lab0 --ez summary true
chat lab4 --ez silent true
chat lab3
tile_is 1 2 grouped-returned "a summary alert did not bring back its one conversation"
log "the summary alert brought back the conversation it was for, and not its sibling"
# Past the time in which that alert could be for this update as well.
sleep 5
chat lab4
chat lab0 --ez summary true
tile_is 2 3 grouped-after "a summary alert after its conversation did not bring it back"
log "posted before its summary, a conversation came back too"

tap_text Settings last || fail "no Settings tab"
scroll_to "Notifications on the dashboard" || fail "no Notifications on the dashboard switch"
[ "$(checked "Notifications on the dashboard")" = true ] || fail "notifications are not on before they are turned off"
touch /out/card-go-off
for _ in $(seq 60); do
    grep -q "press open-to-turn-off" /out/receiver.txt && break
    sleep 1
done
sleep 4
tap_text "Notifications on the dashboard" || fail "the switch was not tapped"
[ "$(checked "Notifications on the dashboard")" = false ] || fail "the switch did not turn off"
tile_is 0 3 turned-off "notifications turned off left rows"
log "turned off on the phone, the card and the rows went"
touch /out/card-go-done
