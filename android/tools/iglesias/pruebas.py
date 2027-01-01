#!/usr/bin/env python3
"""Checks for selection, independent maps and compact on-device order."""
from indice import church, encode
import struct
def item(name='', source='n', **tags):
    return church([source,7,40,-3,[name],tags])
assert item(religion='christian',amenity='place_of_worship')
assert item(amenity='place_of_worship',denomination='roman_catholic')
for s in ('church','chapel','basilica','cathedral','parish_church','hermitage'):
    assert item(building=s),s
for s in ('Iglesia de la Paz','Basílica de la Sagrada Familia','O Santuario','Ermita Nova',
        'Igrexa de San Pedro', "L’Església de Sant Miquel",'Capella de Sant Ramon',
        'Done Petri eliza','Santutegi zaharra','Santa Katalina baseliza','Capilla del Carmen',
        'Catedral de la Almudena','Parròquia de Santa Maria','A Igrexa de Santa María',
        'Colegiata de San Martín','Ermida de San Xusto',"S'Ermita de Sant Antoni"):
    assert item(s,source='ign'),s
    assert item(s,amenity='place_of_worship'),s
for s in ("Puente de la Ermita","Ca l’Ermita","A Ponte da Ermida","Camping Eliza","Área recreativa de la Ermita",
        'Casa de la Iglesia','Cortijo de la Ermita','Capellanía','Cal Iglesia','Caseta del Cura',
        'Escuela de San Pedro','Casa Parroquial','Ermita en ruinas','Antigua iglesia',
        'Elizaldeko Etxea','Ermita (ruinas)','La Casa de la Iglesia','Capilla abandonada'):
    assert not item(s,source='ign'),s
for args in (dict(amenity='school',religion='christian'),dict(religion='christian',landuse='cemetery'),
        dict(amenity='place_of_worship',religion='muslim'),dict(denomination='sunni',amenity='place_of_worship'),
        dict(religion='christian',historic='wayside_cross'),dict(historic='ruins',building='church'),
        dict(building='church',disused='yes'),dict(amenity='restaurant',building='chapel'),
        dict(building='church',tourism='museum'),dict(amenity='place_of_worship',religion='buddhist'),
        dict(office='religion',religion='christian')):
    assert not item(**args),args
assert item(amenity='place_of_worship',religion='christian',tourism='attraction')
assert not item('Iglesia',amenity='place_of_worship',religion='muslim')
assert item('Iglesia de Santiago',historic='monument',amenity='place_of_worship',religion='christian')
assert item('Santa Eulàlia',amenity='place_of_worship')
assert not item('Centro Cultural',amenity='place_of_worship')
assert encode([(41.0,1.0),(35.0,-5.0),(41.0,1.0)])==struct.pack('>4sIiiii',b'IGL1',2,35000000,-5000000,41000000,1000000)
print('Selección de iglesias y formato binario correctos')
