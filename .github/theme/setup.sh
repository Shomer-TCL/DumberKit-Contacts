#!/usr/bin/env bash
# made-up contacts, like tools/ci/copies_check.py does it
raw=content://com.android.contacts/raw_contacts data=content://com.android.contacts/data
row() { adb shell "content insert --uri $data --bind raw_contact_id:i:$1 --bind mimetype:s:vnd.android.cursor.item/$2 $3"; }
person() { # name number [email]
  adb shell "content insert --uri $raw --bind account_type:n: --bind account_name:n:"
  id=$(adb shell "content query --uri $raw --projection _id" | grep -o '_id=[0-9]*' | cut -d= -f2 | sort -n | tail -1)
  row "$id" name "--bind data1:s:$1"
  row "$id" phone_v2 "--bind data1:s:$2 --bind data2:i:2"
  if [[ -n ${3:-} ]]; then
    row "$id" email_v2 "--bind data1:s:$3 --bind data2:i:1"; row "$id" note "--bind data1:s:Neighbor"
    row "$id" phone_v2 "--bind data1:s:2025550109 --bind data2:i:3"
  fi
}
person Aaron 2025550101 aaron@example.com
person Berel 2025550102; person Chaim 2025550103; person Dovid 2025550104; person Esther 2025550105; person Faigy 2025550106
adb shell "content update --uri $raw --bind starred:i:1 --where _id=2"
for group in Family Shul; do adb shell "content insert --uri content://com.android.contacts/groups --bind title:s:$group --bind account_type:n: --bind account_name:n:"; done
group=$(adb shell "content query --uri content://com.android.contacts/groups --projection _id" | grep -o '_id=[0-9]*' | cut -d= -f2 | sort -n | head -1)
row 1 group_membership "--bind data1:i:$group"; row 2 group_membership "--bind data1:i:$group"
sleep 3
