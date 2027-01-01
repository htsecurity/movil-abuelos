# Preparar y probar el mapa

La aplicación incluye [los dos ficheros de datos y su atribución](../voice_assets/iglesias/). Cada fichero conserva la licencia de su fuente. Las licencias de los datos se indican en [FUENTES.txt](../voice_assets/iglesias/FUENTES.txt). Se pueden leer directamente en el repositorio y en la ruta `assets/iglesias/` del APK. No se combinan en una nueva base de datos. El teléfono calcula la distancia más corta entre ambos resultados en memoria.

Para compilar la app basta con los ficheros incluidos. Para regenerarlos partiendo de las fuentes públicas, usa una carpeta de trabajo aparte con los extractos `spain.osm.pbf`, `canary-islands.osm.pbf` y `NGBE_gml.zip` indicados en FUENTES.txt. Los extractos se renuevan periódicamente. Si usas otra fecha, documenta la nueva edición y comprueba la cobertura y los recuentos antes de distribuirla.

Desde la raíz del proyecto, con Python 3, osmium, Shapely 2 y un archivo GeoJSON de provincias con 52 elementos y la propiedad `name` por elemento, en longitud y latitud en grados, puedes ejecutar lo siguiente. El informe de cobertura también necesita NumPy y SciPy.

```sh
python3 -B android/tools/iglesias/extraer.py datos/NGBE_gml.zip datos/spain.osm.pbf datos/canary-islands.osm.pbf
python3 -B android/tools/iglesias/indice.py datos salida
python3 -B android/tools/iglesias/cobertura.py salida datos/provincias.geojson > cobertura.csv
```

El extractor conserva edificios y lugares de culto candidatos. El índice excluye elementos cerrados o con otro uso conocido, deduplica dentro de cada fuente y guarda solo puntos ordenados. El informe comprueba que cada territorio tenga alguna referencia. No certifica que estén todos los edificios.

Las pruebas sin red se ejecutan con `bash android/tools/iglesias_selftest.sh` y `bash familia-android/tools/iglesias_selftest.sh`. Verifican el formato, la selección, el radio, el tratamiento de la precisión y de las señales antiguas, las zonas solapadas y las órdenes del ajuste.
