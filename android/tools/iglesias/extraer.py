#!/usr/bin/env python3
"""Stage public map inputs in JSONL. No phones, no user locations and no network."""
from pathlib import Path
import html, json, re, sys, zipfile

BUILDINGS = ('church','chapel','cathedral','basilica','hermitage','shrine','wayside_chapel','parish_church','pilgrimage_church','church_orthodox')
FILTERS = [('amenity', 'place_of_worship'), ('place_of_worship', 'church'),
           ('place_of_worship','chapel'), ('religion','christian'),
           ('historic','church'), ('historic','chapel'), ('historic','cathedral'),
           ('historic','hermitage'), ('historic','monastery'), ('amenity','monastery'),
           ('amenity','church'), ('amenity','chapel')]
FILTERS += [(k, v) for k in ('building','building:use') for v in BUILDINGS]

def emit(file, kind, key, lat, lon, names, meta):
    if not (27 < lat < 45 and -19 < lon < 6):
        raise ValueError(f'Unexpected coordinates {kind}/{key} {lat} {lon}')
    file.write(json.dumps([kind,key,round(lat,7),round(lon,7),names,meta],
                          ensure_ascii=False,separators=(',',':'))+'\n')

def ngbe(src, file):
    with zipfile.ZipFile(src) as z:
        for path in z.namelist():
            if not re.fullmatch(r'gn_NamedPlace_building\d+\.gml',path): continue
            xml = z.read(path).decode('utf-8')
            for feature in xml.split('<gn:NamedPlace ')[1:]:
                coords = re.search(r'<gml:pos>([^<]+)</gml:pos>',feature)
                if not coords: raise ValueError("Missing position")
                lat,lon = map(float,coords[1].split())
                names = list(dict.fromkeys(html.unescape(n) for n in re.findall(r'<gn:text>([^<]+)</gn:text>',feature)))
                key = re.search(r'<base:localId>([^<]+)</base:localId>',feature)[1]
                emit(file,'ign',key,lat,lon,names,{})

def osm(src, file):
    import osmium
    from shapely import from_wkb
    from shapely.geometry import LineString,Polygon
    processor = (osmium.FileProcessor(str(src)).with_locations('sparse_mem_array')
                 .with_areas(osmium.filter.TagFilter(*FILTERS))
                 .with_filter(osmium.filter.TagFilter(*FILTERS)))
    wkb = osmium.geom.WKBFactory()
    incomplete=set()
    for obj in processor:
        if obj.is_relation(): continue
        if obj.is_area():
            if obj.from_way(): continue  # closed ways already processed below
            try:
                geom = from_wkb(bytes.fromhex(wkb.create_multipolygon(obj)))
            except RuntimeError as err:
                # An incomplete boundary in a regional extract need not lose every
                # later church. Closed member ways are already handled separately.
                if 'invalid area' not in str(err):raise
                rings=[[(n.lon,n.lat) for n in r if n.location.valid()] for r in obj.outer_rings()]
                ring=max(rings,key=len,default=[])
                print("Incomplete relation",obj.orig_id(),"outer nodes",len(ring),file=sys.stderr)
                if len(ring)<4 or ring[0]!=ring[-1]:
                    incomplete.add(obj.orig_id())
                    continue
                geom=Polygon(ring)
            key,kind = obj.orig_id(),'r'
        elif obj.is_way():
            xy = [(n.lon,n.lat) for n in obj.nodes if n.location.valid()]
            if len(xy)<2: continue
            geom = Polygon(xy) if len(xy)>=4 and xy[0]==xy[-1] else LineString(xy)
            key,kind = obj.id,'w'
        else:
            lat,lon = obj.location.lat,obj.location.lon
            key,kind = obj.id,'n'
        if kind!='n':
            if geom.is_empty: continue
            p = geom.centroid
            if geom.geom_type!='LineString' and not geom.covers(p): p=geom.representative_point()
            lon,lat = p.x,p.y
        tags = dict(obj.tags)
        names = [tags[k] for k in ('name','name:es','name:ca','name:gl','name:eu','official_name','alt_name') if k in tags]
        useful = {k:v for k,v in tags.items() if k.split(':')[0] in
          ('religion','denomination','amenity','building','disused','abandoned','ruins','demolished',
           'historic','place_of_worship','tourism','construction','landuse','shop','leisure','office','man_made','memorial','destroyed','razed','deconsecrated','was')}
        emit(file,kind,key,lat,lon,names,useful)

    if incomplete: recover(src,file,incomplete)

def recover(src,file,incomplete):
    # Some real buildings have overlapping outer rings rejected by libosmium.
    # Only use their own member nodes, and only for compact, complete footprints.
    import osmium as o
    from shapely.geometry import MultiPoint
    def select(kind,ids):
        return o.FileProcessor(str(src),kind).with_filter(o.filter.IdFilter(list(ids)))
    members={}
    for rel in select(o.osm.RELATION,incomplete):
        members[rel.id]=([m.ref for m in rel.members if m.type=='w' and m.role in ('','outer')],dict(rel.tags))
    wayids={i for ids,t in members.values() for i in ids}
    ways={w.id:[n.ref for n in w.nodes] for w in select(o.osm.WAY,wayids)}
    nodeids={n for ids in ways.values() for n in ids}
    coords={n.id:(n.location.lon,n.location.lat) for n in select(o.osm.NODE,nodeids)}
    for key,(ids,tags) in sorted(members.items()):
        if not ids or not all(i in ways for i in ids):raise ValueError(f'No outer ways for {key}')
        hull=MultiPoint([coords[n] for w in ids for n in ways[w]]).convex_hull
        w,s,e,n=hull.bounds
        if not (0<e-w<0.003 and 0<n-s<0.003):raise ValueError(f'Check footprint for {key}')
        p=hull.centroid
        emit(file,'r',key,p.y,p.x,[tags.get('name','')],tags)
        print('Recovered from outer ways:',key,file=sys.stderr)

if __name__ == '__main__':
    for name in sys.argv[1:]:
        src = Path(name)
        dest = src.with_suffix('.jsonl')
        tmp = dest.with_suffix('.tmp')
        with tmp.open('w',encoding='utf-8') as file:
            (ngbe if src.suffix=='.zip' else osm)(src,file)
        tmp.replace(dest)
        print(dest, 'rows', sum(1 for _ in dest.open()),flush=True)
