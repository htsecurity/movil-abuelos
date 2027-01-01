"""Cross-check opt-in, provider separation and the family contract in the public build."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

root = Path(__file__).resolve().parents[3]
phone = root / 'android/src/org/abueloos/os'
family = root / 'familia-android/src/org/abueloos/familia'
ios = root / 'ios/Sources'

def code(folder, filename):
    return (folder / filename).read_text(encoding="utf-8")

monitor = code(phone, 'ChurchMonitor.java')
# A fused provider can send an old satellite fix with a new timestamp. It used to
# cancel every fresh GPS request, leaving the phone quiet after departure.
assert 'LocationManager.FUSED_PROVIDER' not in monitor
assert 'LocationManager.GPS_PROVIDER' in monitor and 'LocationManager.NETWORK_PROVIDER' in monitor
receive = monitor.split('private void receive(')[1].split('private boolean listen(')[0]
assert receive.index('if (satellite)') < receive.index('stopGps()')
assert 'LocationConsent.allowed(c)' in monitor and 'ChurchVisit.usable(' in receive
assert 'FamilySyncClient.' not in monitor and 'CloudApi.' not in monitor
service = code(phone, 'AbueloCoreService.java')
assert 'if (ChurchQuiet.configured(this)) return ownFix;' in service
assert 'setInterruptionFilter(' not in service
assert 'ChurchSound.external(audio)' in service and 'unregisterAudioDeviceCallback(' in service
sound = code(phone, 'ChurchSound.java')
assert 'STREAM_ALARM' not in sound and 'STREAM_VOICE_CALL' not in sound
assert 'if (dnd) return true;' in sound and '!external(audio)' in sound
assert 'tele.put("in_quiet_mode", AbueloStore.otherQuietActive(c))' in code(phone, 'FamilySyncClient.java')
assert 'ChurchQuiet.forgetIfMoved(c)' in code(phone, 'LocationConsent.java')
assert 'getString(ENABLED, "")' in code(phone, 'ChurchQuiet.java')
row = code(phone, 'RemoteChurch.java')
assert 'ChurchQuiet.active' not in row and 'ChurchQuiet.visit' not in row
assert 'LocationConsent.accept' not in row and 'setPermissionGrantState' not in row
for endpoints in [code(phone, 'ChurchSwitch.java'), code(family, 'ChurchSetting.java'), code(ios, 'ChurchSetting.swift')]:
    for identifier in ('"button:churches"', '"sound:churches"'):
        assert identifier in endpoints
for card in [code(family, 'ChurchCard.java'), code(ios, 'ChurchSetting.swift')]:
    assert 'select=version_name' in card and 'select=status,issued_at' in card
    assert not re.search(r'latitude|longitude|LocationManager|CLLocation', card)
versions = [ET.parse(root / p / 'AndroidManifest.xml').getroot().get(
    '{http://schemas.android.com/apk/res/android}versionName') for p in ('android', 'familia-android')]
for guide in (*root.glob('README*.md'), root / 'docs/index.html'):
    assert '/download/v' + versions[0] + '/Familia-' + versions[1] + '.apk' in guide.read_text(), guide.name
print("OK — local visits, protected sound, family contract and download links")
