"""Every hair / beard model the game's hairStyles.xml and beardStyles.xml name, with how it is groomed."""
import os
import xml.etree.ElementTree as E
G = "/games/steamapps/common/ProjectZomboid/projectzomboid/media/"
S = G + "models_X/Skinned/"


def styles():
    """[(key = lower-case model path under Skinned, file under Skinned without .x, gender m / f / b, texture kind, style name)] unique by key"""
    out, seen = [], set()
    files = {}
    for d in ("Hair", "Beards"):
        for f in os.listdir(S + d):
            if f.endswith(".x"):
                files[(d + "/" + f[:-2]).lower()] = d + "/" + f[:-2]
    for x in ("hairStyles/hairStyles.xml", "hairStyles/beardStyles.xml"):
        for s in E.fromstring(open(G + x, encoding="utf-8-sig").read()):
            m = (s.findtext("model") or "").replace("\\", "/").lower()
            k = m.split("skinned/")[-1]
            if not m or k in seen:
                continue
            seen.add(k)
            tx = s.findtext("texture")
            kind = {"F_Hair_White": "white", "F_Hair_Braids": "braid", "F_HairCurly_Long": "curlylong", "F_HairCurly_Short": "curlyshort"}[tx]
            out.append((k, files[k], {"male": "m", "female": "f", "style": "b"}[s.tag], kind, s.findtext("name")))
    return out


UP = ("hair_bun", "f_hair_back", "hair_spike")  # put up: combed from the hairline to the crown
TIGHT = lambda name: any(q in name.lower() for q in ("hat", "ponytail", "crewcut", "picard", "baldspot", "recede", "demi", "mohawkshort"))
# left as the game's: plaits, rows and glued spikes are shapes of their own that single strands lose
SKIP = lambda kind, name: kind == "braid" or any(q in name.lower() for q in ("cornrows", "libertyspikes", "mohawkspike", "mohawkfan"))
LONG = ("Long", "Metal", "Fabian", "Mullet", "Kate", "Rachel", "Bob", "Grungey", "PonyTail", "HatLong", "OverEye")


def config(name, gender, kind):
    if gender == "b":
        seg = {"enableScalpHair": "off", "enableEyebrows": "off"}
        return {"pipeline": {"segmentation": seg}}
    tr = {}
    if "curly" in kind:
        tr = {"curlAmount": 0.55, "curlFrequency": 3.2, "tipFlyaways": 0.2}
    long = any(k in name for k in LONG)
    return {"pipeline": {"segmentation": {"hairstyleType": "longFemale" if long else "shortMedium", "facialHairMode": "none", "enableEyebrows": "off"}, "trace": tr}}


if __name__ == "__main__":
    for s in styles():
        print(*s)
