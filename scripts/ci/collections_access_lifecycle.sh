# Sourced only inside the isolated upgrade job. Every revoke, mount and provider
# reset happens outside instrumentation. The same private ledger spans all runs.
collections_phase() {
  local phase=$1 output logs rc=0
  echo "ATLAS_COLLECTIONS phase=$phase volume=$uuid"
  adb logcat -c || return 1
  output=$(adb shell am instrument -w -r -e atlasCollectionsPhase "$phase" \
    -e atlasCollectionsVolume "$uuid" \
    -e class nl.atlas.gallery.featurecollections.CollectionsAccessLifecycleTest "$RUNNER" 2>&1) || rc=$?
  printf '%s\n' "$output"
  logs=$(adb logcat -d -s ATLAS_COLLECTIONS:I) || { echo "$logs"; return 1; }
  printf '%s\n' "$logs"
  [[ $rc == 0 && $output == *"OK (1 test)"* ]] || {
    echo "::error::ATLAS_COLLECTIONS phase=$phase instrumentation exit=$rc"
    return 1
  }
  [[ $logs == *"phase=$phase counts="* ]] || {
    echo "::error::ATLAS_COLLECTIONS phase=$phase missing ledger evidence"
    return 1
  }
}

collections_full_access() {
  adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_IMAGES &&
    adb shell pm grant nl.atlas.gallery android.permission.READ_MEDIA_VIDEO
}

# sm returns before vold and the external storage service finish mounting.
collections_wait_volume() {
  local volumes id state fs attempt
  for ((attempt=0; attempt<45; attempt++)); do
    volumes=$(adb shell sm list-volumes public | tr -d '\r') || return 1
    echo "$volumes"
    while read -r id state fs; do
      [[ $id == public:* && $state == "$1" ]] || continue
      if [[ -z $volume ]]; then
        [[ " $old_ids " != *" $id "* && $fs =~ ^[[:xdigit:]]{4}-[[:xdigit:]]{4}$ ]] || continue
        volume=$id
        uuid=$fs
      fi
      [[ $id == "$volume" && ( $state == unmounted || $fs == "$uuid" ) ]] && return 0
    done <<< "$volumes"
    sleep 1
  done
  echo "::error::ATLAS_COLLECTIONS sm list-volumes public expected $volume $1 $uuid"
  return 1
}

collections_steps() {
  local old_ids disks disk packages provider attempt current permission result
  collections_full_access || return 1
  collections_phase seed || return 1
  for permission in READ_MEDIA_IMAGES READ_MEDIA_VIDEO READ_MEDIA_VISUAL_USER_SELECTED; do
    echo "ATLAS_COLLECTIONS pm revoke $permission"
    adb shell pm revoke nl.atlas.gallery "android.permission.$permission" || return 1
    adb shell pm clear-permission-flags nl.atlas.gallery "android.permission.$permission" user-set user-fixed || return 1
  done
  # The permission controller grants READ_MEDIA_VISUAL_USER_SELECTED for the picked row.
  collections_phase selected || return 1
  collections_full_access || return 1
  collections_phase full || return 1

  disks=$(adb shell sm list-disks | tr -d '\r') || return 1
  old_ids=$(adb shell sm list-volumes public | awk '{printf "%s ", $1}') || return 1
  virtual_started=1
  adb shell sm set-virtual-disk true || return 1
  for ((attempt=0; attempt<30; attempt++)); do
    current=$(adb shell sm list-disks | tr -d '\r') || return 1
    echo "$current"
    disk=$(comm -13 <(sort <<< "$disks") <(sort <<< "$current"))
    [[ $disk =~ ^disk:7,[0-9]+$ ]] && break
    sleep 1
  done
  # Only partition the newly created loop device, never an existing disk.
  [[ $disk =~ ^disk:7,[0-9]+$ ]] || { echo "::error::No new virtual disk after sm set-virtual-disk true"; return 1; }
  echo "ATLAS_COLLECTIONS sm partition $disk public"
  adb shell sm partition "$disk" public || return 1
  collections_wait_volume mounted || return 1
  collections_phase mounted || return 1
  echo "ATLAS_COLLECTIONS sm unmount $volume"
  adb shell sm unmount "$volume" || return 1
  collections_wait_volume unmounted || return 1
  collections_phase unmounted || return 1
  echo "ATLAS_COLLECTIONS sm mount $volume"
  adb shell sm mount "$volume" || return 1
  collections_wait_volume mounted || return 1
  collections_phase remounted || return 1

  packages=$(adb shell pm list packages providers.media.module | tr -d '\r') || return 1
  echo "$packages"
  provider=${packages#package:}
  [[ $provider == com.android.providers.media.module || $provider == com.google.android.providers.media.module ]] || return 1
  echo "ATLAS_COLLECTIONS pm clear $provider"
  result=$(adb shell pm clear "$provider") || { echo "$result"; return 1; }
  echo "$result"
  [[ ${result%$'\r'} == Success ]] || return 1
  collections_phase reset
}

collections_access_lifecycle() {
  local status=0 volume='' uuid=none virtual_started=0
  [[ ${GITHUB_ACTIONS:-} == true && $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || {
    echo "::error::ATLAS_COLLECTIONS requires the isolated GitHub emulator"; return 1
  }
  echo "::group::ATLAS_COLLECTIONS real media access lifecycle"
  collections_steps || status=1
  collections_full_access || status=1
  collections_phase cleanup || status=1
  if ((virtual_started)); then adb shell sm set-virtual-disk false || status=1; fi
  adb shell pm clear nl.atlas.gallery || status=1
  echo "::endgroup::"
  return "$status"
}
