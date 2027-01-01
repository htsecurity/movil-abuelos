#!/usr/bin/env python3
"""Offline QA. Do not mix the two sources or use province boundaries in either binary."""
import json,struct,sys
from pathlib import Path
import numpy as np
from shapely import contains_xy,geometry,prepare
from scipy.spatial import cKDTree
def coords(p):
    data=p.read_bytes()
    sig,n=struct.unpack_from('>4sI',data)
    assert sig==b'IGL1' and len(data)==8+n*8
    return np.frombuffer(data[8:],dtype='>i4').reshape(-1,2).astype(float)/1e6
def metres(points):
    phi,lam=np.radians(points).T
    return 6371008.8*np.column_stack((np.cos(phi)*np.cos(lam),np.cos(phi)*np.sin(lam),np.sin(phi)))
path=Path(sys.argv[1])
osm,ign=[coords(path/(name+'.bin')) for name in ['osm','ign']]
maps=[osm,ign]
layers=json.loads(Path(sys.argv[2]).read_text())['features']
assert len(layers)==52
counts=[]
for f in layers:
    poly=geometry.shape(f['geometry']);prepare(poly)
    cnt=[int(contains_xy(poly,x[:,1],x[:,0]).sum()) for x in maps]
    counts.append((f['properties']['name'],*cnt))
print('Territorio,OSM,IGN')
for d in sorted(counts):print(*d,sep=',')
assert all(d[1]+d[2]>0 for d in counts)
print('Cobertura territorial:',len(counts),'de 52',file=sys.stderr)
dist=cKDTree(metres(osm)).query(metres(ign))[0]
print('Referencias de IGN a más de 90 m de OSM:',(dist>90).sum(),file=sys.stderr)
print('Suma de referencias de OSM e IGN sin deduplicar:',len(osm)+len(ign),file=sys.stderr)
