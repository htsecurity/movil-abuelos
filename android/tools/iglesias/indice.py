#!/usr/bin/env python3
"""Independent church point indices for AbueloOS. Standard library only."""
import json,re,struct,sys,unicodedata
from pathlib import Path
from extraer import BUILDINGS

def fold(s):
    return ''.join(t for t in unicodedata.normalize("NFKD",s.casefold())
                   if not unicodedata.combining(t)).strip()

# In the IGN input we use only the "building" layer. Not road names, villages or crosses.
PREFIX = re.compile(r"^(?:(?:a|o|el|la|sa|es|real|santa|santo|nueva|nova|nueva iglesia|the)\s+|[ls]['’])?"
        r"(?:iglesia|iglesia-cat[eé]dral|iglesia parroquial|iglesia colegiata|eglesia|ilesia|esglesia|igrex[ai]|igreja|"
        r"parroquia|parroqui[ae]l|ermita|ermida|hermita|capilla|capela|capella|bas[ií]lica|colegiata|colexiata|col[.·]legiata|"
        r"catedral|concatedral|catedralicia|seu catedral|santuario|santuari|santutegi[a]?|templo parroquial|"
        r"eliza|baseliza|kapera|katedrala|ermitage|church|chapel|cathedral)\b")
SUFFIX = re.compile(r"\b(?:eliza|baseliza|eleiza|baselizea|kapera|katedrala|santutegia|basilika|parrokia|"
                    r"church|chapel|cathedral|ermita|ermida|esglesia|ermitea)\s*$")
OTHER = re.compile(r"^(?:casa|casas|caseta|cortijo|cal|can|corral|escola|torre|cementerio|colegio|mas|masia|caserio|"
                   r"camping|area|chalets|ca|majada|campillo|huerta|albergue|poligono|estacion|puente|el cortijo|la casa|o pazo|almazara|molino|centro|ruinas|hotel|restaurante|palacio|venta|"
                   r"parroquia civil|parroquia rural)\b")
CLOSED = re.compile(r"\b(?:ruina[s]?|ruines|ruinas?|derruida|ruinosa|abandonad[ao]|desaparecida|demolida|"
                    r"desacralizada|desacralitzat|restos|antigua iglesia|antiga esglesia|en construccion)\b")
DENOM={'catholic','roman_catholic','catholic_church','romancatholic','ortodox','orthodox','anglican','evangelical',
       'evangelista','evangelica','protestant','baptist','pentecostal','adventist','seventh_day_adventist',
       'lutheran','christian','methodist','presbyterian','mormon','latter_day_saints','jehovahs_witness',
       'jehovahs_witnesses','greek_orthodox','russian_orthodox','romanian_orthodox','reformed','coptic'}
TYPES=set(BUILDINGS)

def name_ok(n):
    if CLOSED.search(n) or OTHER.search(n):return False
    if PREFIX.match(n):return True
    if re.search(r"\b(?:de |da |de la |do |d['’]|[lns]['’] ?)(?:ermita|ermida|iglesia|capilla|chapel|church|capela|esglesia)$",n):return False
    return bool(SUFFIX.search(n))

def church(record):
    source,_,_,_,names,t=record
    words=[fold(n) for n in names]
    if any(CLOSED.search(n) for n in words): return False
    if source=='ign':return any(name_ok(n) for n in words)
    if any(k.split(':')[0] in ('disused','abandoned','ruins','demolished','construction',
          'deconsecrated','destroyed','razed') and v not in ('no','false','0') for k,v in t.items() if not (k=='disused:building' and v=='public' and t.get('amenity')=='place_of_worship')):return False
    if t.get('historic') in ('ruins','wayside_cross','tomb','memorial','wayside_shrine'):return False
    if t.get('building') in ('ruins','collapsed','construction','destroyed','demolished','mosque','synagogue'):return False
    if t.get('amenity','') not in ('place_of_worship','church','chapel',''):return False
    if t.get('shop') or t.get('office') or t.get('leisure'):return False
    worship=t.get('amenity') in ('place_of_worship','church','chapel')
    if not worship and t.get('tourism') in ('museum','hotel','apartment','hostel','guest_house','gallery'):return False
    rel=set(t.get('religion','').lower().split(';'))-{''}
    if rel and not rel.issubset({'christian','catholic','orthodox','protestant','christianity'}):return False
    if any(t.get(k) in TYPES for k in ('building','building:use','place_of_worship','historic','amenity')):return True
    if not worship:return False
    if rel or set(t.get('denomination','').lower().split(';')) & DENOM:return True
    return any(name_ok(n) or re.match(r"^(?:(?:sa |la |el )?(?:san|santa|santo|sant|santa maria|virgen (?:de|del)|mare de deu|nuestra senora|capelleta|cristo|sagrado corazon|cor de jesus|jesus)\b)",n) for n in words)

def points(paths):
    for path in paths:
        with path.open(encoding='utf-8') as f:
            for row in map(json.loads,f):
                if church(row):yield row[2:4]

def encode(items):
    coords=sorted({(round(lat*1e6),round(lon*1e6)) for lat,lon in items})
    if not coords or not all(27_000_000 < la < 45_000_000 and -19_000_000 < lo < 6_000_000 for la,lo in coords):
        raise ValueError('Empty or geographically invalid file')
    return struct.pack('>4sI',b'IGL1',len(coords))+b''.join(struct.pack('>ii',*p) for p in coords)

if __name__=='__main__':
    raw,out=map(Path,sys.argv[1:3])
    out.mkdir(parents=True,exist_ok=True)
    for source,files in [('ign',['NGBE_gml.jsonl']), ('osm',['spain.osm.jsonl','canary-islands.osm.jsonl'])]:
        data=encode(points(raw/name for name in files))
        n=(len(data)-8)//8
        print(source,n,'puntos',flush=True)
        if n < {'osm':20000,'ign':7000}[source]:raise ValueError('Incomplete extract')
        (out/(source+'.bin')).write_bytes(data)
