#!/bin/sh
# Stands in for adb and a phone: /storage is the folder $STORIQ_FAKE_PHONE, and commands run on this computer.
R="$STORIQ_FAKE_PHONE"
[ -n "$R" ] || R="$(dirname "$0")/phone"
if [ "$1" = devices ]; then printf 'List of devices attached\nTEST1\tdevice\n\n'; exit; fi
[ "$1 $2 $3 $4 $5" = "-s TEST1 shell -T sh" ] || exit 9
{ echo 'getprop() { [ "$1" = ro.product.model ] && echo "Test Phone"; }'; sed "s#/storage#$R/storage#g"; } > "$R/script.$$"
{ PATH="${STORIQ_FAKE_PATH:-$PATH}" sh "$R/script.$$" 2>&3 | sed "s#$R/storage#/storage#g"; } 3>&2
rm "$R/script.$$"
