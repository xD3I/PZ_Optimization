import sys, csv
for run in sys.argv[1:]:
    v = []
    for r in csv.DictReader(open(run + '/sysmon.csv')):
        try: v.append(float(r['cpu_pct']) * 16 / 100 - float(r['game_cpu_pct']) / 100)
        except (ValueError, TypeError): pass
    v2 = v[len(v) // 4:]  # past the boot
    print("%-55s other cores: mean %.2f  p90 %.2f  (%d samples)" % (run.split('/')[-1][:55], sum(v2) / max(1, len(v2)), sorted(v2)[int(0.9 * len(v2))] if v2 else 0, len(v2)))
