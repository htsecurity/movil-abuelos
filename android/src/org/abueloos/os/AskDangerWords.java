package org.abueloos.os;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The words of a danger, in Spanish and in Italian (normalized: no accents, lower case). Help dials nobody, so these are
 * wide: in doubt it is a danger.
 *
 * {@link #always} is the floor: what 3.4.3 answered with help is help here whatever else she says, and the only way out is
 * that the whole sentence is one of {@link #everyday}. AskFloorSelfTest holds both. The rest came later and goes on top of
 * it: there {@link #harmless} takes out the same words when they say something else («me muero de risa»). It never sees the
 * floor, and each of its rows says the harmless words one by one: a free word there takes a cry away («me muero de un dolor»).
 *
 * In the tables, «_» is up to two words that change nothing, «~» is «muy», «un poco» and the like, «#» is «mucho», «un» and
 * the like before a noun, and «*» is any ending.
 */
final class AskDangerWords {
    /** The words that were help in 3.4.3. No row is ever taken from here. */
    final Pattern always;
    /** Whole sentences of every day with those words: something small fell from her, it snowed, it hurts no more. */
    final Pattern everyday;
    /** Not a danger here. Only for the tables below. */
    final Pattern harmless;
    /** About her: «me he cortado», «no puedo levantarme», «una ambulancia». */
    final Pattern her;
    /** Whoever it is about: fire, smoke, gas, blood, an intruder. Not on the television. */
    final Pattern there;
    /** Somebody with her who cannot come to the telephone: help offers somebody else. */
    final Pattern cannot;
    /** Somebody with her who is hurt or ill, and may still answer. */
    final Pattern hurt;
    /** The same, only of her partner, who lives with her: anybody else may be ill at their own home. */
    final Pattern partner;
    /** «No responde», only of her partner: anybody else may be away from the telephone. */
    final Pattern silent;
    /** «En la tele», «en las noticias dicen». */
    final Pattern onTv;
    /**
     * «Mañana me puede ayudar mi nieto» tells what somebody will do, and «me puede ayudar» is a cry. It is matched with
     * {@link #KIN} in place of «nieto» and {@link #NAME} in place of «Luis». No capital is ever in what she said.
     */
    final Pattern promised;
    static final String KIN = "KIN";
    static final String NAME = "NAME";
    /** «Se ha roto la cadera»: not a thing that broke. */
    final Set<String> body;

    private static final AskDangerWords SPANISH = spanish();
    private static final AskDangerWords ITALIAN = italian();

    static AskDangerWords now() {
        return Language.italian() ? ITALIAN : SPANISH;
    }

    private AskDangerWords(String body, String muy, String mucho, String[]... tables) {
        this.body = new HashSet<>(Arrays.asList(body.split("\\|")));
        Pattern[] p = new Pattern[tables.length];
        for (int i = 0; i < p.length; i++) p[i] = compile(tables[i], muy, mucho);
        always = p[0];
        everyday = p[1];
        harmless = p[2];
        her = p[3];
        there = p[4];
        cannot = p[5];
        hurt = p[6];
        partner = p[7];
        silent = p[8];
        onTv = p[9];
        promised = p[10];
    }

    private static Pattern compile(String[] rows, String muy, String mucho) {
        String all = String.join("|", rows).replaceAll("\\((?!\\?)", "(?:").replace("*", "\\w*")
                .replace("_", "(?:\\w+ ){0,2}").replace("~", "(?:(?:" + muy + ") ){0,3}").replace("#", "(?:(?:" + mucho + ") ){0,3}");
        return Pattern.compile("\\b(?:" + all + ")\\b");
    }

    /** When, who and what they will do, in any order. Never without a day or an hour to come, nor with «hija», whom she talks to. */
    private static String[] promises(String later, String leads, String helps) {
        String kin = leads + " " + KIN + "( " + NAME + ")?";
        String who = "(" + kin + "|(" + KIN + " )?" + NAME + ")";
        return new String[]{later + " " + who + " " + helps, later + " " + helps + " " + who, who + " " + later + " " + helps, who + " " + helps + " " + later,
                helps + " " + kin + " " + later, helps + " " + later + " " + kin};
    }

    private static AskDangerWords spanish() {
        String body = "cabeza|frente|cara|boca|labio|labios|nariz|ojo|ojos|oreja|cuello|nuca|hombro|hombros|brazo|brazos|codo|muneca|mano|manos|dedo|dedos|"
                + "pecho|costilla|costillas|espalda|barriga|tripa|vientre|estomago|cadera|culo|pierna|piernas|rodilla|rodillas|tobillo|pie|pies|femur|hueso|"
                + "lengua|diente|cuerpo|lado|corazon|rinon|una una";
        String care = "(?!lavad|pintad|tapad|peinad|mirad|secad|cuidad|operad|puest|limpiad|depilad|curad|calentad|afeitad|maquillad)\\w+";
        String food = "comida|cena|arroz|pan|tostada|tostadas|pollo|lentejas|garbanzos|cocido|guiso|sofrito|cebolla|ajos|leche|tortilla|carne|pescado|bizcocho|"
                + "tarta|croquetas|patatas|pizza|galletas|cafe|sopa|caldo|pure|mayonesa|nata|macarrones|verdura|filete|filetes|huevos|salsa|te|plato|sol|bombilla";
        String sick = "infarto|ictus|ataque|derrame|embolia|trombo|trombosis|convulsion|convulsiones|lipotimia|sincope|desmayo|colapso|mareo|vahido|patatus|"
                + "telele|ahogo|calambre|calambrazo|bajada|subida|bajon|dolor|colico|hemorragia|vomitos|angina de pecho";
        String hit = "golpe|golpes|golpazo|porrazo|trompazo|tortazo|batacazo|trastazo|costalada|contra|en (el|la|los|las) (" + body + ")";
        String stranger = "(alguien|gente|(un|una|unos|unas|dos) (hombre|hombres|persona|personas|desconocido|desconocida|desconocidos|extrano|extranos|tio|tios|tipo|tipos|"
                + "mujer|senor|chico|chicos|encapuchado))";
        String poison = "lejia|amoniaco|detergente|suavizante|quitamanchas|friegasuelos|matarratas|aguarras|acetona|alcohol|colonia|champu|veneno";
        String bad = "(dormid|paralizad|hinchad|torcid|morad|infectad|insensibl|ensangrentad)\\w*";
        String room = "(casa|piso|rellano|portal|cocina|pasillo|salon|bano|habitacion|cuarto|dormitorio|terraza|balcon|ventana|patio|jardin|tejado|garaje)";
        String the = "(el|la|los|las|un|una|unos|unas|mis?)";
        // What falls every day. Anything else may have hurt somebody: «se me ha caído el techo», «…el crío», «…la olla».
        String thing = "(vasos?|platos?|tazas?|copas?|cucharas?|tenedor|tenedores|botella|jarra|servilleta|mando|movil|telefono|gafas|lentillas|audifonos?|dentadura|llaves|baston|"
                + "muleta|andador|libro|periodico|revista|carta|boli|lapiz|peine|pinzas?|pendientes?|anillo|reloj|bolso|monedero|cartera|monedas?|papel|papeles|pan|pastillas?|panuelo|zapatillas?)";
        String its = "( (de la (tele|puerta|tension|noche|ropa)|del (coche|pelo|oido|portal)|de (casa|cerca|lejos|leer|ver)))?";
        String line = "((el|la) )?(internet|wifi|linea)";
        String when = "(hoy|ayer|anoche|esta (noche|manana|tarde))";
        String weather = "((una|un|la|el|mucha|mucho|bastante|tanta|poca|buena|buen|gran|menuda|algo de) |(una|un|la) (buena|buen|gran|menuda) )?(nevada|nieve|lluvia|granizo|granizada|tormenta|helada|chaparron)";
        // What it is dark for, or the letters small: «enciende la luz, que no veo». Not «he encendido la luz y no veo», nor «hace una hora que no veo».
        String ask = "((enciende*|prende*|pon|ponme|dame|da|necesito) (la |una |mas |)(luz|luces|linterna)( (de|del|en) (la |el )?" + room + ")?|(dime )?que hora es|dime la hora|"
                + "(lee|lees|leer|leeme|leerme|dime|tengo) (el |los |mis |)(mensajes?|whatsapp)|(lee|lees|leer|leeme|leerme|dime|(dime )?que) (la |las )?(caja de (la |las )?)?(pastillas?|medicinas?)"
                + "( (es|son|me tocan?|(me )?tomo|tengo que tomar(me)?))?( hoy| ahora)?)";
        // Lost all of a sudden, or in one eye, it is a danger whatever she asks for.
        String sudden = "de (repente|pronto|golpe)";
        String seen = "(?<!\\b(" + sudden + "|ojo( (derecho|izquierdo))?) (ya |casi |y |que |es que )?)no veo( nada| bien)?+(?! (" + sudden + "|(\\w+ ){0,3}ojo)\\b)";
        // The day she goes to the hospital. Not «llevo así desde el martes, tengo que ir al hospital».
        String days = "(lunes|martes|miercoles|jueves|viernes|sabado|domingo)";
        String day = "(cuando|donde|el " + days + "( que viene| proximo)|(?<!\\bdesde (el|la|esta|el otro|por la|hace un|hace una|hace media) )(hora|dia|manana)|(?<!\\bdesde )el " + days + ")";
        String[] always = {
                "caido", "me (cai|he caio)", "me (encuentro|siento) mal", "estoy mal[oa]?", "me duele*", "me ahogo", "no puedo (respirar|levantarme)", "socorro", "auxilio",
                "emergencia*", "ambulancia", "urgencias", "mareo", "maread[oa]", "112"};
        String[] everyday = {
                // It fell from her: «se ME ha caído», next to the thing. Not «se ha caído», which may be somebody; only a line falls by itself.
                "se (me|nos) (ha|han) caido (al suelo )?(" + the + " )?" + thing + its + "( al suelo)?", "(" + the + " )?" + thing + its + " se (me|nos) (ha|han) caido( al suelo)?",
                "se (me |nos |)ha caido " + line, line + " se (me |nos |)ha caido",
                // It snowed.
                "(" + when + " )?(ha|han) caido " + weather + "( " + when + ")?",
                // What she answers when somebody asks how she is. Not «no me duele la rodilla»: with its comma it may be «no, me duele».
                // Nor what stopped hurting in her chest or her head: that may still be serious.
                "ya no me duelen? (nada|(el|la|los|las) (rodillas?|piernas?|pies?|espalda|brazos?|manos?|muelas?|dientes?))", "no me duele nada"};
        String[] harmless = {
                // Ways of speaking.
                "(muero|muriendo|morir|morirme|caigo|partido) de (la )?(risa|hambre|sueno|sed|ganas|calor|frio|verguenza|pena|envidia|aburrimiento|cansancio|curiosidad|nervios|asco|rabia|gusto|alegria|emocion)",
                "me muero por (un|una|ver*|ir)", "(calor|frio|hambre|sueno|sed|ganas|risa|verguenza) que me muero", "(algo|infarto|ataque|patatus) (de (la |)|del )(risa|susto|alegria|emocion|gusto)",
                "hierve la sangre", "pegado (el sol|un susto|la gripe)", "robado el (sitio|puesto)", "picado (un |el |)mosquitos?", "picado la curiosidad", "encerrad[oa] en (mi |)casa (por|porque|con|todo|desde)",
                // A remedy for the pain, or no pain.
                "(pastillas?|medicinas?|jarabe|crema|pomada|parche|algo|tomo|tomar|cita|dentista|unidad) (\\w+ ){0,2}(para|contra|por|del) (el |la |)(dolor|fiebre)", "dolor de muelas", "(no tengo|sin|menos|(quitado|pasado|ido|bajado) (el|la)) (dolor|fiebre)",
                // Hair, nails, clothes, food.
                "caida del (pelo|cabello)", "(cortado|corte|quemado|roto|rompi|partido|pinchado) (el |la |los |las |un |una |mis? |)(pelo|cabello|melena|flequillo|puntas|coleta|barba|bigote|cejas|unas|una una|gafas|vestido|falda|"
                        + "blusa|camisa|pantalon|medias|bata|zapatilla|pan|jamon|queso|tomate|fruta|manzana|melon|tarta|globo|rueda)",
                "me he quemado (un poco |)(con|en|al|tomando) (el |la |)(sol|playa|piscina)",
                "(cortado|apagado|roto) la luz", "(quemado|quemando|ardiendo|cortado) (el |la |los |las |un |una |)(" + food + ")", "(" + food + ") (se (me |nos |)(ha|han|esta|estan) |esta |estan )~(quemado|quemando|quemad[oa]s?|ardiendo|cortad[oa])",
                // Fire, smoke and gas in their place.
                "a fuego (lento|fuerte|medio|bajo)", "(al|en el) fuego", "(apaga|baja|sube|enciende) el fuego", "fuego de (la |las |los |)(chimenea|" + food + ")", "(tienes|tiene|dame|me das) fuego",
                "(ya no|no|ni|sin) (hay |huele |huelo |es |sale |veo |)(a |ningun |nada de |mucho |un |el )?(fuego|incendio|humo|gas|quemado|butano)",
                "humo (de (la |las |los |un |)(chimenea|barbacoa|castanas|cigarros?|cigarrillos?|puros?)|del (tabaco|cigarro|puro))", "(soporto|aguanto|molesta|gusta) (el )?humo",
                // She cannot see what it is dark for. Alone, or with anything else, «no veo nada» is a danger.
                ask + " (es )?(que |porque )?(ya )?" + seen, seen + " (me |puedes |podrias )?" + ask,
                // Blood in its place.
                "(analisis|pruebas?|donantes?|banco|extraccion|transfusion|hermanos?|hermanas?|morcilla) de sangre", "(sac|don|extra)\\w+ (de )?sangre", "(mala|misma|pura) sangre", "ya no (me |)(sangr\\w+|sale sangre)",
                // What was seen, told or is long over.
                "(pelicula|peli|serie|novela|libro|cuento) (de|sobre) (los |las |la |el |un |una )?+\\w+", "(politicos|bancos?|todos) son (unos |todos |)ladrones",
                "(tuvo|tuve) (un |una |)(" + sick + ")", "(" + sick + "|muert[oa]) (hace (\\w+ ){0,2}(anos?|meses|tiempo)|el ano pasado)"};
        String[] her = {
                // She fell, or cannot get up or move.
                "me (caigo|escurri|resbale|tropece)", "me voy (a caer|al suelo)", "estoy caid[oa]", "caida", "(me |)he _(escurrido|resbalado|tropezado)",
                "no me (levanto(?! hasta)|muevo(?! del?\\b)|sostengo|tengo (de|en) pie)", "no (puedo|consigo|logro) _(levantarme|moverme|incorporarme|enderezarme|andar|caminar|sostenerme)",
                "no me (puedo|consigo) _(levantar|mover|incorporar|enderezar|sostener)", "no (puedo|consigo) (?!(lavar|secar|pintar|peinar)me)\\w+ (el|la|los|las|un|una|mi|mis) (" + body + ")",
                "no (me |)(puedo|consigo) _(poner|ponerme|estar|tener|tenerme|quedarme) (de|en) pie", "(no tengo|sin|me faltan|me fallan) (las |)fuerzas",
                "(estoy|sigo|llevo|me he quedado) ((?!viendo|mirando|buscando)\\w+ ){0,4}en el suelo", "(estoy|sigo|llevo|me he quedado) _(tirad[oa]|atrapad[oa]|atascad[oa]|enganchad[oa]|encerrad[oa]|paralizad[oa]|sin (el |)(conocimiento|sentido|aire))",
                "no (me |)(puedo|consigo) salir (de|del) (la |)(bano|banera|ducha|cama|cuarto|habitacion|ascensor|aqui|sillon)",
                // She cannot breathe, speak or see.
                "me _(ahog|asfixi|atragant)*", "me falta _(aire|aliento|respiracion)", "no me (entra|llega) (el |)aire", "cuesta _respirar", "no (puedo |me deja |)_respir*",
                "respiro ~(mal|fatal)", "no (me |)puedo tragar(?! a\\b)", "no puedo (hablar|ver)(?! (con|la|el|los|las|ahora|mas|a)\\b)", "se me traba", "no me (salen las palabras|sale (la voz|hablar))",
                "veo _(doble|borroso|nublado|negro|lucecitas|chiribitas)", "se me nubla", "he perdido la vista", "se me ha ido (la (vista|voz|fuerza)|el habla)", "me he quedado cieg[oa]", "no veo( nada| bien)?(?! (la|el|los|las|a|al|en|que|por|mi|mis|con|de (cerca|lejos)|un|una|ni|nada|bien)\\b)", "no veo (\\w+ ){0,4}ojo",
                "ojo (\\w+ ){0,2}no veo", sudden + " (ya |casi |y |que |es que )?no veo", "no veo (nada |bien )?" + sudden,
                // She is dying, or wants to.
                "me _(muero|muriendo|morir)", "quiero (morir|morirme)", "no quiero (seguir viviendo|vivir)(?! (en|con|aqui|alli)\\b)", "matarme", "suicid*", "quitarme (la vida|de en medio)",
                // She is hurt.
                "me he _(cortado|quemado|abrasado|escaldado|roto|partido|clavado|pinchado|golpeado|torcido|dislocado|lastimado|herido|lesionado|electrocutado|intoxicado|"
                        + "envenenado|abierto _cabeza|hecho _(dano|brecha|herida|corte|esguince|sangre))", "que dano", "sangro", "estoy _sangrando", "me he " + care + " (el|la|los|las|un) (\\w+ (en|con) (el|la) )?(" + body + ")", "me (ha|han) (atropellado|arrollado|mordido|picado|cortado|quemado|tirado (un|una|al)|hecho ~dano)", "me (corte|queme|rompi|clave|torci|golpee)", "me estoy (cortando|quemando|abrasando)", "me (\\w+ ){0,5}(hirviendo|ardiendo)", "me ha saltado _aceite", "(atropell|apunal|electrocut)*", "accidente",
                "me (he|ha|han) dado _(" + hit + "|corriente)", "me (di|he pegado|pegue) _(" + hit + ")", "golpe _en la cabeza", "(vaya|menudo|que) golpe",
                // She faints, is ill or in pain.
                "me (he |voy a |estoy |)(desmay|desvanec|mare)*", "(he perdido|pierdo) (el|la) (conocimiento|sentido|conciencia|equilibrio)",
                "me (da|dan|esta dando) vueltas", "se me va la cabeza", "me ha dado (algo(?! (de|para)\\b)|_(" + sick + "))", "me (esta|va a) (dando|dar) (algo|_(" + sick + "))",
                "(me (encuentro|siento|noto)|estoy|ando) ~(mal|malamente|mal[oa]|malit[oa]|malisim[oa]|fatal|peor|rar[oa]|debil|enferm[oa]|ardiendo|temblando|vomitando|indispuest[oa])",
                "me he \\w+ (muy |)fatal", "me estoy quedando (fri[oa]|sin (fuerzas|voz))", "me he quedado (clavad|ties)[oa]", "me (he puesto|estoy poniendo) ~(mal|mal[oa]|malit[oa]|malisim[oa]|enferm[oa]|peor)", "no (me (encuentro|siento)|estoy) _bien",
                "dolor", "fiebre", "(tirito|tiritando|tiritona)", "(?<!\\bno )(tengo|siento|noto) #(dolores|nauseas|escalofrios|palpitaciones|taquicardia|diarrea|vertigo|vertigos|pinchazos)",
                "(pinchazo|pinchazos|punzada|punzadas|presion|opresion|peso) _en (el|la|todo el) (" + body + ")",
                "me (aprieta|oprime|quema|arde) _pecho", "pecho me (aprieta|oprime|quema|arde)", "se me sale el corazon", "corazon (\\w+ ){0,3}(rapido|deprisa|a mil|disparado|desbocado)", "me (late|va) ~(rapido|deprisa|mal|raro) _corazon",
                "me (ha |)(subido|bajado|disparado) _(azucar|tension|fiebre)", "(bajada|subida|bajon) de (azucar|tension)", "tengo _(azucar|tension) ~(alt[oa]|altisim[oa]|baj[oa]|bajisim[oa]|disparad[oa]|"
                        + "por las nubes|por los suelos|a \\d+)", "(vomito|vomitando|devolviendo|he vomitado|de vomitar)", "me tiembla*", "(paro|dejo) de temblar",
                // Something of hers does not work.
                "no (me |)siento _(" + body + ")", "no me (responde|responden) _(" + body + ")", "(me noto|me siento|tengo) _(" + body + ") ~(rar[oa]s?|mal|fatal|como un[oa]?)", "(" + body + ") no me responden?",
                "se me (ha|han|esta|estan) _(dormido|paralizado|torcido|hinchado|hinchando|abierto|salido|nublado) _(" + body + "|herida|puntos|vista)",
                "(se me|me) (duermen?|paralizan?|hinchan?|doblan?|fallan?|flojean?|pesan?) _(" + body + ")", "no me (sostienen?|aguantan?) _(" + body + ")",
                "(tengo|se me) (\\w+ ){0,3}(" + body + ") ~(" + bad + "|muert[oa]|rot[oa])", "(" + body + ") se me (\\w+ ){0,3}(" + bad + ")", "herida",
                // Pills, poison, something swallowed.
                "me he (equivocado|confundido|pasado) _(pastilla|pastillas|medicina|medicinas|medicamento|dosis|insulina)", "insulina _(dos veces|de mas)", "bebido (un|una) \\w+ de (" + poison + ")", "(tomado|tomo|tragado|bebido) _(demasiad[oa]s?|de mas|dos veces|el doble|todas las|"
                        + "muchas pastillas|bote|" + poison + ")", "tomado _(pastilla|pastillas|medicina|medicinas) (de mi \\w+|que no (era|es|tocaba)|equivocad[oa]s?|caducad[oa]s?)", "me he tragado (un|una|el|la) (hueso|espina|moneda|pila|diente|dentadura|boton|cristal|aguja|tapon)",
                "se me ha (clavado|atravesado|quedado) _(espina|hueso|cristal|aguja)",
                // Somebody hurts her or robs her.
                "(quitado|llevado|robado|tirado de) _(bolso|cartera|dinero|monedero|joyas|cadena)", "me (?!he\\b)(\\w+ ){0,3}(robado|robando|robar|atracado|atracando|atracar|pegado|pegando|pegar|empujado|atacado|atacando|atacar|amenazado|"
                        + "amenazando|agredido|golpeando|apunalado|matar|hacer dano|haciendo dano|secuestrar|violar|violado|encerrado|siguiendo)", "me (roban|atracan|pegan|pega|atacan|"
                        + "amenazan|amenaza|persiguen|persigue|matan)", "me sigue _(hombre|alguien|chico|tipo)",
                // She cries for help, or for those who come.
                "((ven|venid|venir|vengan) (a |)|(alguien|podeis|puedes|puede|pueden|podria|teneis que|tienes que|tiene que) |^)(ayudarme|socorrerme)(?! (a \\w+r(me|lo|la|los|las|le|les)?|con)\\b)", "ambulancias", "urgencia",
                "ciento doce", "uno uno dos", "1 1 2", "061", "091", "092", "062", "016", "en peligro", "corro peligro",
                "no se (lo |)que me pasa", "(me (pasa|esta pasando|ha pasado) algo|algo me (pasa|esta pasando|ha pasado))",
                "(llama|llame|llamad|llamen|llamar|avisa|avise|avisad|avisar|quiero|necesito|venga|vengan|manda|hace falta) _(policia|bomberos|guardia civil|samur)",
                "necesito (que |a )?alguien", "(manden|mandad|mande|manda|envien) _alguien", "por dios que alguien", "que (me|nos) (ayude|socorra|saque) alguien(?! (a \\w+r(me|lo|la|los|las|le|les)?|con)\\b)",
                "(?<!\\b(en que|como) )(me|nos) (puede|puedes|pueden|podeis|podria|podrias) ayudar(?! (a \\w+r(me|lo|la|los|las|le|les)?|con)\\b)", "(sacadme|sacame|saqueme|saquenme) de aqui",
                // «Venga» is dropped before (AskIntents.FILLERS): «que venga alguien, llama a mi hija», «que venga un médico». Not «que alguien llame a mi hija»,
                // nor «creo que alguien llama a la puerta».
                "que alguien( (me|nos) (ayude|socorra|saque)| ya| rapido| corriendo| pronto| llama(?! ((a|en) (la|mi|esta|nuestra) puerta|al (timbre|telefonillo|portero)|a casa)\\b|$)|$)", "(?<!\\b(creo|parece|dice|dicen|oigo|oido|se|es) )que alguien llama$",
                "que (un|una|el|la|los) (medico|medica|doctor|doctora|policia|bomberos)( (ya|rapido|corriendo|pronto)|$)", "(necesito|venga|hace falta|trae) (a )?(un|una|el|la) (medico|medica|doctor|doctora|enfermera)",
                // Not «¿cuándo tengo que ir al hospital?», nor «tengo que ir al hospital el martes», nor «el martes tengo que ir al hospital».
                "(llevadme|llevame|lleveme|llevenme|quiero ir|quiero que me lleven|necesito ir) _hospital(?! a (ver|visitar)\\b)",
                "(?<!\\b" + day + " )tengo que ir _hospital(?! (el (\\d+|dia|proximo|mes|" + days + ")|a (ver|visitar|por|recoger|que me|hacerme|las?|una)|"
                        + "manana( por| a las| temprano|$)|pasado|esta (tarde|noche|semana))\\b)"};
        String[] there = {
                "fuego", "incendi*", "(hay|veo|salen|en) (las |unas |muchas )?llamas", "humo", "(salen|salta|saltan|echa|echando) chispas", "chispazo", "cortocircuito", "corto circuito",
                "(ha|han) (explotado|estallado|reventado|petado)", "explosion", "(huele|olor|apesta|peste|tufo) (\\w+ ){0,3}(a|de) _(quemad[oa]|chamuscad[oa]|gas|butano)",
                "se (me |nos |le )?((ha|han|esta|estan) )?(quema|queman|quemando|quemado|prendido|incendiado)", "(esta|estan) ardiendo", "(?<!me )arde",
                "(escape|fuga|perdida) de (gas|butano)", "gas _abierto", "(dejado|deje) _(gas|plancha|brasero|estufa|horno|sarten|olla|cazo|hornillo)",
                "sangre", "sangr(o|a|an|ar|ando|ado)", "desangr*", "hemorragia*",
                "infarto", "ictus", "embolia", "trombosis", "angina de pecho", "convulsion*", "ataque (al corazon|cardiaco|epileptico|de (asma|ansiedad|panico))",
                "(tirar|tirarse|tirarme|saltar) por (el balcon|la ventana)", "matarse", "(un|una|hay) (\\w+ )?(senor|senora|hombre|mujer|chico|chica|persona|nino|nina|anciano|anciana) _(tirad[oa]|en el suelo|herid[oa])",
                "ladron", "ladrones", "atracador*", "(oigo|oyen|oido) _(pasos|ruidos)", "intrus[oa]s?", "(han|ha|estan) (entrado|entrando) (a robar|por la ventana)", "han entrado (a robar )?en (mi |la |nuestra |el )?(casa|piso)",
                "(ha|han) (entrado|metido|colado) " + stranger, stranger + " _(ha|han) (entrado|metido|colado)", stranger + " _dentro", stranger + " _(en|por) (el |la |mi |nuestra )?" + room + "(?! de la)",
                "(forz|romp|revent|aporre)(an|ando|ado|ar|en|iendo|er) _(puerta|cerradura|ventana)", stranger + " _(intentando|intenta|quiere|quieren) (abrir|entrar)",
                "(estan|esta|intentan|intenta|quieren|" + stranger + ") _(intentando |queriendo |intenta |quiere )?(abrir|entrar) _(puerta|cerradura|ventana|casa|piso)"};
        String[] cannot = {
                "no (puede )?respira(r)?", "respira _(mal|rar[oa]|fatal|dificultad)", "no (se (me |nos )?)?despierta(?! a\\b)", "no (se (me |nos )?)?mueve(?! del?\\b)", "no reacciona", "no abre los ojos", "no puede hablar", "no tiene pulso",
                "inconsciente", "(sin|perdido el) (conocimiento|sentido)", "se (me |nos )?ha (desmayado|desplomado|desvanecido|ahogado|atragantado|asfixiado|electrocutado)", "esta desmayad[oa]", "se ha quedado (ties|rigid|paralizad)[oa]", "se desmaya",
                "se (me |nos )?(esta )?(ahoga|ahogando|asfixia|asfixiando|atraganta|atragantando|muere|muriendo)", "les? (ha|esta|va a) (dado|dando|dar) (algo|la corriente|_(" + sick + "))", "(tiene|ha tenido) un (infarto|ictus|ataque|derrame)",
                "espuma por la boca", "tiene los ojos en blanco", "se (me |nos )?(esta poniendo|ha puesto) ~(blanc[oa]|morad[oa]|azul)", "esta (como (ido|ida)|desorientad[oa])", "dice cosas (raras|sin sentido)", "esta (\\w+ y )?~(blanc[oa]|palid[oa]|morad[oa]|azul|muert[oa](?! de\\b))", "delira", "delirando"};
        String[] hurt = {
                "se (me |nos )?ha (vuelto a )?(caido|caer)", "se cayo", "se (me |nos )?ha _(cortado|quemado|roto|partido|golpeado|herido|lastimado|mareado|pinchado|clavado|torcido|resbalado|tropezado|escurrido|"
                        + "envenenado|intoxicado|hecho _(dano|brecha|herida)|dado _golpe|dado contra)", "se (me |nos )?ha " + care + " (el|la|los|las|un) (" + body + ")", "tiene _(" + body + ") ~(torcid|paralizad|hinchad|morad)[oa]s?", "se (me |nos )?ha puesto (muy (mal|mal[oa])|fatal|peor|malisim[oa])",
                "se ha (tragado|bebido|tomado) _(moneda|pila|boton|canica|demasiad[oa]s|todas las|" + poison + ")", "(esta|sigue|lo he encontrado|la he encontrado|se ha quedado) _en el suelo", "esta tirad[oa]",
                "esta ~(sangrando|vomitando|temblando|sudando|atrapad[oa]|herid[oa]|grave|fatal|malisim[oa])", "esta muy (mal|mal[oa]|malit[oa]|enferm[oa])", "se queja _(" + body + ")", "(echa|le sale) _sangre", "sangra", "vomita", "le duele*",
                "tiene #(dolor|dolores|fiebre)", "no (se )?puede _(levantar|levantarse|mover|moverse|andar|incorporarse)", "no se (me )?levanta(?! (hasta|antes|temprano|pronto)\\b)", "se (me |nos )?esta poniendo ~(peor|mal|mal[oa])",
                "se encuentra ~(mal|fatal)", "les? han? (pegado|atracado|atropellado|mordido|apunalado|picado)", "ha tenido un accidente"};
        String[] partner = {
                "esta ~(mal|mal[oa]|enferm[oa]|maread[oa]|rar[oa]|ardiendo)", "se siente ~mal", "no (se encuentra|se siente|esta) _bien", "se (me |nos )?ha (puesto (mal|mal[oa])|muerto)", "no habla(?! (mucho|con|de|ni)\\b)", "no (me|nos) (conoce|reconoce)"};
        String[] silent = {"no (me |nos )?responde(?! _(telefono|movil|fijo|llamadas|mensajes|whatsapp)\\b)", "no (me|nos) contesta(?! _(telefono|movil|fijo|llamadas|mensajes|whatsapp)\\b)"};
        String tv = "(tele|television|telediario|noticias|pelicula|serie|novela|radio|periodico)";
        String[] onTv = {"(en|por) (el |la |las |los |una |un )?" + tv, tv + " (que|dicen|dice|han|ha|dicho|sale|salen|pone|ponen|hay)"};
        String[] promised = promises("(?<!\\b(desde|hasta) )((pasado )?manana|luego|despues|mas tarde|otro dia|esta (tarde|noche)|el " + days + "( que viene| proximo)?|(el|la) \\w+ (que viene|proxim[oa]))",
                "(mis?|nuestr[oa]s?|el|la|los|las|una?)", "(ya |si |tambien )?((me|nos) (puede|pueden|podria|podrian) ayudar|(puede|pueden|podria|podrian|va a|van a) (venir a )?ayudar(me|nos))");
        return new AskDangerWords(body, "muy|mucho|bastante|un|poco|algo|tan|cada|vez|mas|ya|hoy|otra|todo|toda|realmente|super",
                "un|una|unos|unas|mucho|mucha|muchos|muchas|muchisimo|muchisima|bastante|tanto|tanta|demasiado|demasiada|algo|de|el|la|fuerte|fuertes|terrible|horrible|muy|gran|poco",
                always, everyday, harmless, her, there, cannot, hurt, partner, silent, onTv, promised);
    }

    private static AskDangerWords italian() {
        String body = "testa|fronte|faccia|viso|bocca|labbro|naso|occhio|occhi|orecchio|collo|nuca|spalla|spalle|braccio|braccia|gomito|polso|mano|mani|dito|dita|petto|costola|costole|"
                + "schiena|pancia|stomaco|anca|gamba|gambe|ginocchio|ginocchia|caviglia|piede|piedi|femore|osso|lingua|dente|corpo|lato|cuore|rene|bacino";
        String care = "(?!lavat|pettinat|truccat|mess|asciugat|curat|pulit|scaldat|copert|dipint|depilat|guardat)\\w+";
        String food = "cibo|cena|pranzo|riso|pane|toast|pollo|lenticchie|sugo|cipolla|latte|frittata|carne|pesce|torta|biscotti|patate|pizza|caffe|minestra|brodo|pasta|verdura|bistecca|uova|arrosto|"
                + "te|piatto|lampadina";
        String sick = "infarto|ictus|attacco|embolia|trombosi|convulsione|convulsioni|svenimento|collasso|malore|capogiro|crampo|calo|sbalzo|dolore|colica|emorragia|crisi|colpo";
        String fun = "(dal |dalla |dalle |di |per (la |lo |)|dallo )(ridere|risate|gioia|emozione|spavento)";
        String stranger = "(qualcuno|gente|(un|uno|una|degli|delle|due) (uomo|uomini|persona|persone|sconosciuto|sconosciuta|sconosciuti|estraneo|estranei|tipo|tizio|tizi|donna|signore|ragazzo|ragazzi))";
        String poison = "candeggina|ammoniaca|detersivo|ammorbidente|smacchiatore|acetone|alcol|veleno";
        String bad = "(addormentat|paralizzat|gonfi|stort|viol|infettat|insensibil)\\w*";
        String room = "(casa|pianerottolo|scale|cucina|corridoio|salotto|soggiorno|bagno|camera|stanza|terrazzo|balcone|finestra|cortile|giardino|tetto|garage|appartamento)";
        String the = "(il|lo|la|l|i|gli|le|un|uno|una|dei|delle|degli|due|il mio|la mia|i miei|le mie)";
        // What falls every day, as in Spanish.
        String thing = "(bicchier[ei]|piatt[oi]|tazz[ae]|cucchiaio?|forchett[ae]|bottiglia|tovagliolo|telecomando|telefono|cellulare|telefonino|occhiali|lenti|dentiera|chiav[ei]|bastone|stampella|libro|giornale|"
                + "rivista|lettera|penna|matita|pettine|mollett[ae]|orecchin[oi]|anello|orologio|borsa|portafoglio|monet[ae]|soldi|foglio|fogli|cart[ae]|pane|pillol[ae]|pastigli[ae]|fazzoletto|ciabatt[ae])";
        String line = "((la|l|il) )?(linea|internet|wifi)";
        String when = "(oggi|ieri|stanotte|stamattina|stasera|ieri sera)";
        String weather = "((la|una|tanta|molta|poca|un po di) )?(neve|pioggia|grandine|nevicata|grandinata)";
        // What it is dark for, or the letters small, as in Spanish.
        String ask = "(((accendi*|accendere|fammi) (la |una |un po di |piu )?(luce|torcia|pila)|(dammi|voglio) (la |una )torcia)( (di|del|della|dello|in|nel|nella) " + room + ")?|(dimmi )?che (ora e|ore sono)|dimmi l ora|"
                + "(leggi|leggere|leggimi|leggermi|dimmi|ho) (il |i |gli |dei )?(messaggi|messaggio|whatsapp)|(leggi|leggere|leggimi|leggermi|dimmi|(dimmi )?(che|quali)) (la |le )?(scatola (della |delle |di ))?"
                + "(pillol[ae]|pastigli[ae]|medicin[ae]|compress[ae])( (e|sono|devo prendere|prendo|mi tocca|mi toccano))?( oggi| adesso| ora)?)";
        // As in Spanish: all of a sudden, or in one eye.
        String sudden = "(all improvviso|improvvisamente|di (colpo|botto)|(tutto )?(a|d) un tratto)";
        String seen = "(?<!\\b(" + sudden + "|occhio( (destro|sinistro))?) (quasi |e |che |e che )?)non (ci )?vedo piu( niente| nulla| bene)?+(?! (" + sudden + "|(\\w+ ){0,3}occhio)\\b)";
        // The day she goes to the hospital. Not «sto così da lunedì, devo andare in ospedale».
        String days = "(lunedi|martedi|mercoledi|giovedi|venerdi|sabato|domenica)";
        String day = "(quando|dove|domani|" + days + " prossim[oa]|(?<!\\bda (un|mezz) )(ora|giorno)|(?<!\\bda )" + days + ")";
        String[] always = {
                "sono cadut*", "non mi alzo", "non (posso|riesco ad) alzarmi", "sto male", "mi sento (male|malissimo)", "ho un dolore", "mi fa male", "non (respiro|riesco a respirare)", "ho le vertigini",
                "mi gira la testa", "soccorso", "emergenza", "ambulanza", "112", "centododici"};
        String[] everyday = {
                // It fell from her. Never «mi sono caduta» nor «mi sono caduto», which is her.
                "mi (e cadut[oa]|sono cadut[ie]) (per terra )?(" + the + " )?" + thing + "( per terra)?", "(" + the + " )?" + thing + " mi (e cadut[oa]|sono cadut[ie])( per terra)?",
                "e cadut[oa] " + line, line + " e cadut[oa]",
                // It snowed.
                "(" + when + " )?e cadut[oa] " + weather + "( " + when + ")?",
                // What she answers when somebody asks how she is.
                "non mi fa male (niente|nulla)"};
        String[] harmless = {
                // Ways of speaking.
                "(muoio|morendo|morire|mort[oa]|cado) (di|dal|dalla|dalle|dai) (ridere|risate|fame|sete|sonno|caldo|freddo|vergogna|noia|stanchezza|voglia|invidia|curiosita|gioia|rabbia|nuvole)",
                "(caldo|freddo|fame|sonno|sete|voglia|vergogna) (da morire|che muoio)", "(colpo|infarto) " + fun, "bolle il sangue", "(affogo|annego) in un bicchiere", "mi sono rott[oa] le scatole", "rubato il posto",
                "punt[oa] (da |)(una |)zanzar[ae]", "addormentat[oa] in braccio", "chius[oa] in casa (per|perche|con|tutto|da)",
                // A remedy for the pain, or no pain.
                "(pillol[ae]|pastigli[ae]|medicin[ae]|sciroppo|crema|pomata|cerotto|qualcosa|cosa prendo|prendere|visita|dentista) (\\w+ ){0,2}(per|contro|del) (il |la |)(dolore|febbre|mal di \\w+)",
                "(non ho|senza|meno|passat[oa] (il|la)) (dolore|febbre)", "mi fa(nno)? ~meno male", "non mi fa(nno)? piu male",
                // Hair, nails, clothes, food.
                "(tagliat|bruciat|rott|strappat)[oaie] (il |lo |la |l |i |gli |le |un |una |)(capelli|frangia|unghie|unghia|barba|baffi|occhiali|vestito|gonna|camicia|calze|pane|prosciutto|formaggio|mela)",
                "mi sono (bruciat|scottat)[oa] (un po |)(al|col|in|prendendo) (il |)(sole|spiaggia)",
                "(si e|si sono|sta|stanno|e|sono) ~(bruciat[oaie]|bruciando|bollente) ((il|lo|la|l|i|le) )?(" + food + ")", "(" + food + ") (mi |)(si e|si sono|si sta|sta|stanno|e|sono) ~(bruciat[oaie]|bruciando|bollente)",
                // Fire, smoke and gas in their place.
                "a fuoco (lento|basso|medio|vivo|alto)", "(spegni|accendi|abbassa|alza) il fuoco", "sul fuoco", "fuoco del camino",
                "non (c e |sento |vedo |e )(piu |nessun |un |il |odore |puzza |di ){0,4}(fuoco|incendio|fumo|gas|bruciato)", "fumo (della |delle |di |del |dei )(sigarett[ae]|camino|sigaro|barbecue|pipa)",
                // She cannot see what it is dark for.
                ask + " (e )?(che |perche )?" + seen, seen + " (mi |puoi |potresti )?" + ask,
                // Blood in its place.
                "(analisi|esame|esami|prelievo|prelievi|donator[ei]|donatrice|donazione|banca|gruppo|trasfusione) (del|di) sangue", "(don|preleva|tol[gt]|togli)\\w+ (il )?sangue", "non (perdo|esce|c e) piu sangue",
                // What was seen, told or is long over.
                "(film|libro|serie|romanzo) (di|sui|sulla|sul|con) \\w+", "(politici|tutti) sono (tutti |dei )?ladri", "(" + sick + "|mort[oa]) (\\w+ ){0,2}(ann[oi] (fa|scorso)|(molto|tanto|poco) tempo fa)"};
        String[] her = {
                // She fell, or cannot get up or move.
                "(sono|ero) _cadut*", "mi e cadut*", "(cado|sto cadendo|sto per cadere)", "sono _(scivolat|inciampat)[oa]", "non mi (muovo|reggo)", "non sto in piedi",
                "non (posso|riesco|ce la faccio)( piu)?( a| ad)? _(alzarmi|rialzarmi|muovermi|camminare|sollevarmi|reggermi|stare in piedi)", "non (posso|riesco a) (?!(lavar|asciugar|truccar)mi)\\w+ (il|lo|la|l|i|le|un) (" + body + ")", "non riesco a (tirarmi su|alzarmi)",
                "non mi (posso|riesco)( piu)?( a| ad)? (alzare|rialzare|sollevare|muovere)(?! (prima|presto)\\b)",
                "non ho (piu |)(le |)forze", "(sono|sto|mi trovo|rimast[oa]) _(per terra|a terra|sul pavimento)",
                "(sono|rimast[oa]) _(chius|bloccat|intrappolat|incastrat)[oa]", "non (posso|riesco a) uscire (dal|dalla|da) (bagno|vasca|doccia|letto|camera|ascensore|qui)",
                // She cannot breathe, speak or see.
                "(mi sento |sto |)soffoc*", "mi (sto strozzando|strozzo|sono strozzat[oa])", "(affogo|annego|sto (affogando|annegando))", "mi manca (il respiro|l aria|il fiato)", "mi si _(chiude|chiudendo|chiusa) la gola", "non mi (arriva|entra) l aria", "fatica a respirare", "respiro ~(male|a fatica)", "non (respiro|(riesco a|posso) _respirare)",
                "non (riesco a|posso) (parlare|deglutire|inghiottire)(?! (con|a|adesso|ora)\\b)", "non mi (escono|vengono) le parole", "non mi viene da parlare", "vedo _(lucine|luci|doppio|annebbiato|sfocato|offuscato|nero)", "vista (annebbiata|offuscata)",
                "non (ci |)vedo piu", "perso la vista", "mi si _(annebbi|offusc|oscur)* (tutto|_vista)", "di traverso",
                "non (ci )?vedo (\\w+ ){0,4}occhio", "occhio (\\w+ ){0,2}non (ci )?vedo", sudden + " (quasi |e |che |e che )?non (ci )?vedo", "non (ci )?vedo (niente |nulla |bene )?" + sudden,
                // She is dying, or wants to.
                "(muoio|sto (morendo|per morire)|mi sento morire)", "voglio (morire|farla finita)", "non voglio (piu |)vivere(?! (in|con|qui)\\b)", "(ammazzarmi|uccidermi|suicid*)",
                // She is hurt.
                "mi sono _(tagliat|bruciat|ustionat|scottat|rott|ferit|punt|slogat|stort|avvelenat|intossicat)[oa]", "mi sono (fatt|dat|pres)[oa] _(male|botta|colpo|taglio|ferita)", "credo di essermi _\\w+", "mi sono " + care + " (il|lo|la|l|i|le|un) (\\w+ (nel|nella|sul|sulla|nell) )?(" + body + ")", "(ho |)(preso|dato) _(botta|botte|scossa)",
                "s?battuto _(testa|ginocchio|schiena|gomito|anca)", "(colpo|botta) (in|alla) testa", "colpo di calore", "sanguino", "sto (sanguinando|perdendo sangue)", "mi (\\w+ ){0,5}(bollente|bollenti)", "mi (e|ha) schizzat[oa] _olio", "mi e entrat[oa] _\\w+ (nel|nella|in|nell) (" + body + ")", "(accoltell|fulminat)*", "incidente", "investit[oa]", "mi ha (morso|investit[oa]|punt[oa])",
                // She faints, is ill or in pain.
                "sven(ut[oa]|ire|go|endo)", "perso (i sensi|conoscenza|coscienza)", "vertigini", "capogir*", "gira (la testa|tutto)", "barcollo", "mi (e venuto|sta venendo|viene) _(" + sick + "|qualcosa)",
                "(sto|mi sento) ~(male|malissimo|peggio|debole|svenire|mancare|stran[oa])", "non (mi sento|sto) (\\w+ ){0,2}bene", "vomit*", "febbre", "dolore", "(?<!\\bnon )ho _(nausea|mal di \\w+)", "ho i brividi",
                "(?<!\\bnon )ho #(dolori|fitta|fitte)", "ferita", "mi (fa|fanno) _male", "(peso|oppressione|fitta|fitte) (al|nel|sul) petto",
                "petto (mi |)(stringe|brucia|fa male)", "stringere il petto", "cuore (mi |)(batte|va) ~(forte|fortissimo|veloce|troppo|all impazzata)", "palpitazioni", "tachicardia", "(tremo|sto tremando|mi (trema|tremano))",
                "calo di (zuccheri|pressione)", "(glicemia|pressione) ~(altissima|alta|bassa|bassissima|alle stelle)",
                // Something of hers does not work.
                "non (mi )?sento (\\w+ ){1,2}(" + body + ")", "(mi sento|ho) _(" + body + ") ~(stran[oaie]|male|come un[oa]?)", "ho _(" + body + ") ~(" + bad + "|rott[oaei])",
                "mi si e (gonfiat|stort|paralizzat|addormentat|apert)\\w+ _(" + body + ")", "mi (cede|cedono|si piegano|si addormenta|si addormentano|si paralizza|si gonfia|si gonfiano) _(" + body + ")",
                // Pills, poison, something swallowed.
                "ho sbagliato _(medicina|medicine|medicinale|pillola|pillole|pastiglia|pastiglie|dose|insulina)", "insulina due volte", "(preso|ingoiato|bevuto|inghiottito) _(tropp[eoi]|troppa|due volte|il doppio|tutte le|" + poison + ")", "preso _(pillola|pillole|pastiglia|pastiglie|medicina|medicine) (di mi[oa] \\w+|sbagliat[ae])", "bevuto un \\w+ di (" + poison + ")",
                "ho (ingoiato|inghiottito) (un|una|il|la) \\w+",
                // Somebody hurts her or robs her.
                "mi (ha|hanno) strappato _(borsa|collana|catenina)", "mi (hanno|ha|stanno|sta|vogliono|vuole) _(rubato|derubat[oa]|rapinat[oa]|picchiat[oa]|aggredit[oa]|spint[oa]|scippat[oa]|minacciat[oa]|accoltellat[oa]|rubando|derubando|picchiando|aggredendo|minacciando|"
                        + "seguendo|picchiare|uccidere|ammazzare|fare del male|rubare)", "mi (picchia|picchiano|minaccia|minacciano|segue|seguono|rubano)",
                // She cries for help, or for those who come.
                "((venite|vieni|venga|vengano) (a|ad)|qualcuno puo|puoi|puo|potete|potrebbe) aiutarmi(?! (ad? \\w+r(e|mi|lo|la|li|le|ci)|con)\\b)", "(?<!\\b(in che cosa|in che|in cosa|come) )(mi|ci) (puo|puoi|potete|possono|potrebbe|potresti) aiutare(?! (ad? \\w+r(e|mi|lo|la|li|le|ci)|con)\\b)", "emergenze", "ambulanze", "urgenza", "cento ?(dodici|tredici|quindici|diciotto)(?! (euro|anni|gradi|metri|chili)\\b)", "uno uno due", "1 1 2", "113", "115", "118", "al (fuoco|ladro)", "(sono|siamo) in pericolo", "mi (succede|sta succedendo|e successo) qualcosa", "cosa mi (succede|sta succedendo)", "(mandate|mandi|manda) _qualcuno", "((tiratemi|tirami|mi tiri|portatemi|portami) fuori|(fatemi|fammi) uscire) (di|da) qu[ia]",
                // «Venga» is dropped before, as in Spanish: «che venga qualcuno, chiama mia figlia».
                "(?<!\\b(credo|spero|aspetto|sembra|pare|penso|dice|dicono|sento|so) )che qualcuno( (mi|ci) (aiuti|soccorra)| ad? aiutar(mi|ci)| subito| presto| di corsa| chiama(?! (alla porta|al (campanello|citofono))\\b)|$)",
                "(chiama|chiamate|chiami|chiamare|avvisa|avvisate|serve|servono|voglio|bisogno|venga|vengano|manda|mandate) _(carabinieri|polizia|pompieri|guardia medica)",
                "(serve|servirebbe|bisogno di|venga|venire) _(un|una|il) (medico|dottore|dottoressa|infermiera)",
                // Not «quando devo andare in ospedale», nor «devo andare in ospedale domani», nor «martedì devo andare in ospedale».
                "(portatemi|portami|mi porti|mi portino|voglio andare) _(in|all) ospedale(?! a (trovare|vedere)\\b)",
                "(?<!\\b" + day + " )devo andare (in|all) ospedale(?! (ad? (trovare|vedere|prendere|fare|farmi|visitare)|alle|per|(domani|dopodomani)( mattina| sera| pomeriggio| alle|$)|"
                        + "il \\d+|" + days + ")\\b)"};
        String[] there = {
                "fuoco", "incendi*", "fiamme", "(c e|esce|viene|vedo|sento|pien[oaei] di|puzza di|odore di) _fumo", "fumo (dappertutto|nero|dalla|dal|in|nella|nel)", "scintille", "corto ?circuito",
                "(puzza|odore) _(di|del) (\\w+ )?(gas|bruciat[oa])", "(sta|stanno) (bruciando|andando a fuoco)", "si (e|sono) (bruciat|incendiat)[oaie]", "brucia (tutto|tutta|la|il|una) ?(casa|cucina|tenda|divano|letto|forno)?", "(casa|cucina) (mi |ci |)brucia",
                "(perdita|fuga) di gas", "gas _(aperto|acceso)", "lasciato _(gas|ferro|stufa|forno|fornello|pentola|padella)", "(e scoppiat[oa]|esplos\\w+)",
                "sangue", "sanguin(o|a|ando|ano)", "dissangu*", "emorragi*", "infarto", "ictus", "embolia", "attacco (di cuore|cardiaco|epilettico|di panico|d asma)", "convulsion*",
                "buttar(si|mi) (dal|dalla) (balcone|finestra)", "ammazzarsi", "(un|una) (\\w+ )?(signore|signora|uomo|donna|ragazzo|ragazza|persona|bambino|bambina|anziano|anziana) _(a terra|per terra|stes[oa]|ferit[oa])",
                "ladro", "ladri", "intrus[oi]", "(sento|sentito) _(passi|rumori)", "sono entrati (i ladri |a rubare |dei \\w+ )?in casa", "(sta|stanno) entrando (a rubare|dalla finestra|in casa)", "(e|sono) entrat[oi] (a rubare|dalla finestra|" + stranger + ")", stranger + " _(e|sono) entrat[oaie]",
                stranger + " _(in|nel|nella|sul|dentro) (la |il )?" + room,
                stranger + " _(cercando di|cerca di|vuole|vogliono) (entrare|aprire)", "(forz|sfond|scassin)(ano|ando|are|ato) _(porta|serratura|finestra)", "(cercano|cerca|cercando|vogliono|provano|provando|tentano) (di |a |ad )?(entrare|aprire) _(porta|serratura|finestra|casa)"};
        String[] cannot = {
                "non (respira|(riesce _a|puo) (respirare|parlare))", "respira _(male|strano|fatica)", "dice cose (strane|senza senso)", "e (disorientat|confus)[oa]", "non (mi |ci )?si (mi |ci )?sveglia", "non (mi |ci )?si (mi |ci )?muove(?! (da|dal|dalla)\\b)", "non reagisce", "non apre gli occhi", "e svenut[oa]", "sta svenendo",
                "(ha perso|priv[oa] di) (i sensi|conoscenza|coscienza|sensi)", "incosciente", "(sta (soffocando|strozzando|morendo|annegando)|soffoca|si strozza|si e strozzat[oa])", "(ha|ha avuto|sta avendo|(gli|le) (e venuto|sta venendo)) (un|una|le) (" + sick + ")",
                "(gli|le) (e venuto|sta venendo) qualcosa", "e mort[oa](?! (di|da)\\b)", "e ~(pallid|pallidissim|cianotic|bianc|bianchissim)[oa]", "delira"};
        String[] hurt = {
                "e (ri)?cadut[oa]", "e _(scivolat|inciampat)[oa]", "si e _(tagliat|bruciat|ustionat|scottat|rott|ferit|slogat)[oa]", "si e (fatt[oa] ~male|sentit[oa] ~male)",
                "(e|sta|resta) ((?!sono)\\w+ ){0,2}(per terra|a terra|sul pavimento)", "(suda|sta sudando)", "scotta", "(perde|perdendo) _sangue", "(sanguina|sta sanguinando|vomita|sta vomitando|sta tremando)", "sta ~(malissimo|peggio)", "sta (molto|tanto) male",
                "e _stes[oa] (in|nel|nella) (bagno|cucina|corridoio|ingresso|doccia|vasca)", "si sente ~male", "non si (ri)?alza(?! (prima|presto)\\b)", "ha _(" + body + ") ~(stort|paralizzat|gonfi|viol)\\w*", "si e " + care + " (il|lo|la|l|i|le|un) (" + body + ")", "ha #(dolore|dolori|febbre)", "non (riesce|puo)( piu)?( a| ad)? _(alzarsi|rialzarsi|muoversi|camminare)", "(gli|le) fa(nno)? _male",
                "ha (ingoiato|inghiottito|bevuto) (un|una|il|la|le|troppe) \\w+", "ha _s?battuto _testa", "(l hanno|lo hanno|la hanno) (picchiat|investit|aggredit)[oa]", "ha avuto un incidente"};
        String[] partner = {
                "sta male", "(e|sta) (malat|stran)[oa]", "non (sta|si sente) _bene", "non parla(?! (molto|con|di|ne)\\b)", "non (mi|ci) riconosce"};
        String[] silent = {"non (mi |ci )?risponde(?! _(telefono|cellulare|chiamate|messaggi|whatsapp)\\b)"};
        String tv = "(tele|tv|televisione|telegiornale|notizie|film|radio|giornale)";
        String[] onTv = {"(a|al|alla|in|nel|nella|sul|sulla|alle|nelle) (la )?" + tv, tv + " (che|dicono|dice|hanno|ha|detto|c e|si vede)"};
        String[] promised = promises("(?<!\\b(da|fino a) )(domani|dopodomani|dopo|piu tardi|stasera|stanotte|(questo|nel) pomeriggio|" + days + "( prossim[oa])?|(il|la) \\w+ prossim[oa]|(il prossimo|la prossima) \\w+)",
                "((il |la |i |le )?(mi[oae]|miei|nostr[oaie])|il|lo|la|l|i|gli|le|una?)", "(gia |si |anche )?((mi|ci) (puo|possono|potrebbe|potrebbero) aiutare|(puo|possono|potrebbe|potrebbero) (venire ad? )?aiutar(mi|ci))");
        return new AskDangerWords(body, "molto|tanto|un|po|piuttosto|cosi|sempre|piu|troppo|gia|oggi|di|nuovo|davvero|proprio|tutto|tutta",
                "un|una|dei|delle|moltissimo|tantissimo|moltissima|tantissima|molto|molta|molti|tanto|tanta|tanti|troppo|forte|forti|terribile|po|di|il|la|gran|brutto|brutta",
                always, everyday, harmless, her, there, cannot, hurt, partner, silent, onTv, promised);
    }
}
