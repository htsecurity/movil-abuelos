// Lista de espera de la web (GitHub Pages). Los valores van vacíos a propósito:
// no hay claves reales en el repositorio. Mientras supabaseUrl o supabaseKey
// estén vacíos, el formulario se esconde y la página dice que la lista abre muy pronto.
//
// Para encenderlo:
//   1. Crea un proyecto NUEVO y gratuito en https://supabase.com
//      Región en la Unión Europea (Frankfurt o París).
//      No reutilices el de la app de la familia. En ese proyecto la clave anon
//      puede leer y cambiar los datos de la familia (migración
//      backend/supabase/migrations/002_pilot_anon_policies.sql), incluida
//      la última posición del móvil.
//   2. SQL Editor → ejecuta entero supabase/waitlist.sql
//   3. Project Settings → API: copia la Project URL y la clave pública
//      anon (a veces se llama publishable). Nunca la service_role ni la secret.
//   4. Pégalas en supabaseUrl y supabaseKey y publica este archivo en la rama
//      que sirve GitHub Pages (main).
//
// Con ese SQL, la clave anon solo puede insertar una fila en public.waitlist.
// No puede leer, cambiar ni borrar la lista, así que se puede publicar aquí.
// La clave service_role no se publica: se salta las reglas.
window.ABUELOOS_WAITLIST = {
  supabaseUrl: "",
  supabaseKey: "",
  contactEmail: "htsecuritygithub@gmail.com",
  repoUrl: "https://github.com/htsecurity/movil-abuelos"
};
