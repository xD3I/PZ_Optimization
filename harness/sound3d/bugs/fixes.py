"""What the sound bug fixes 402, 404 and 406 change, played by the game's own FMOD and banks without a sound device.
usage: python3 -I harness/sound3d/bugs/fixes.py   (from the repository)"""
import os, re
D = os.path.dirname(os.path.abspath(__file__))
exec(open(D + '/lab.py').read())
R = os.path.abspath(D + '/../../..')
listener()
print('402 heartbeat by MoodlePanic')
for p in (0, .25, .5, .75, 1): show(f'  MoodlePanic={p}', play('Character/Foley/Heartbeat', secs=8, MoodlePanic=p))
print('404 the event each silent name gets (peak of 0.1 s blocks in 2 s, the best of 3 plays)')
src = open(R + '/src/pzopt/pzopt/SoundNames.java').read()
low = {k.lower(): k for k in evs}
for name, a, b in re.findall(r'\{"(\w+)", "([^"]+)", (?:"([^"]+)"|null)\}', src):
    ev = b or {'ToggleStove': 'Object/Stove/Toggle', 'MailboxLargeTransferItem': 'Object/LargeContainers/MailboxLarge/TransferItem',
               'PinballMachineAmbience': 'World/Object/PinballMachine', 'CorpseDropByArms': 'Character/Survival/Corpse/DropByArms'}[a]
    ev = low['event:/' + ev.lower()][7:]; best = -140
    for _ in range(3):
        i = new(ev); pos(i, 1, 0, 0); start(i)
        best = max(best, max(db(float(np.sqrt((meter(.1) ** 2).sum()))) for _ in range(20))); stop(i)
    print(f'  {name:28} {best:6.1f} dB  {ev}')
print('406 the tone inside a room, by room type')
for k, val in dict(CameraZoom=0.5, Inside=1, TimeOfDay=0.5, WindIntensity=0.3, HardOfHearing=0, ZoneWaterSide=100).items(): G(k, val)
for n, rt in (('Generic', 0), ('Offices', 171), ('Warehousestorage', 254)):
    G('RoomTypeEx', rt); show(f'  {n} ({rt})', play('World/Ambiance', secs=30, pre=3))
