package org.abueloos.os;

/**
 * Display past order receipts in Italian on the elder's phone while keeping the
 * original result sent to Familia and the signed command protocol unchanged.
 * The target, app name and custom button labels are never translated.
 */
final class ItalianReceipt {
    private ItalianReceipt() {}

    static String show(String result) {
        if (result == null || result.isEmpty()) return "";
        switch (result) {
            case "El móvil se reinició mientras lo hacía. Comprueba cómo quedó y envíala otra vez si hace falta.":
                return "Il telefono si è riavviato. Controlla il risultato e ripeti il comando solo se serve.";
            case "Orden repetida o sin espacio para verificarla.":
                return "Comando già ricevuto o spazio insufficiente per verificarlo.";
            case "No se pudo: el móvil tuvo un error inesperado.": return "Errore imprevisto sul telefono.";
            case "Este móvil aún no está vinculado con la app de la familia.":
                return "Questo telefono non è ancora collegato all’app Familia.";
            case "Esta orden es para otro móvil.": return "Il comando è per un altro telefono.";
            case "La firma no coincide. Vuelve a vincular la app con el código del móvil.":
                return "Firma diversa. Collega di nuovo l’app con il codice del telefono.";
            case "La orden está caducada o tiene la hora mal. Envíala otra vez.":
                return "Comando scaduto o orario errato. Invia di nuovo il comando.";
            case "Esta orden ya se hizo antes; no se repite.": return "Comando già eseguito. Non verrà ripetuto.";
            case "Lista de apps actualizada": return "Elenco delle app aggiornato";
            case "No se pudo subir la lista de apps; se reintentará.": return "Elenco delle app non inviato. Riproverò.";
            case "Orden desconocida: este móvil no sabe hacer eso.": return "Questo telefono non riconosce il comando.";
            case "El nombre de la app no es válido.": return "Nome dell’app non valido.";
            case "No se pudo: AbueloOS no es el administrador de este móvil.":
                return "AbueloOS non gestisce questo telefono.";
            case "No está instalada en su móvil.":
            case "Esa app no está en su móvil.": return "App non installata su questo telefono.";
            case "Por seguridad, esa app no se abre ni se permite a distancia.":
                return "Per sicurezza non puoi aprire o autorizzare questa app a distanza.";
            case "Está hablando por teléfono; no se abre nada durante una llamada.":
                return "Non puoi aprire app durante una chiamata.";
            case "Ahora está atendiendo un aviso. Prueba en un minuto.":
                return "Ora sta seguendo un avviso. Riprova tra un minuto.";
            case "No está instalada en su móvil (o no se puede abrir).": return "App assente o impossibile da aprire.";
            case "El enlace no es válido.": return "Link non valido.";
            case "Los enlaces tienen que empezar por https://": return "I link devono iniziare con https://";
            case "Ese botón ya no está en su móvil.": return "Il pulsante non è più sul telefono.";
            case "Volumen guardado: se pondrá cuando su móvil deje de estar en silencio.":
                return "Volume salvato. Cambierà quando disattivi il silenzioso.";
            case "Volumen guardado: se pondrá en cuanto su móvil pueda.":
                return "Volume salvato. Cambierà appena possibile.";
            default: break;
        }
        if (result.startsWith("Volumen puesto: timbre ")) return result.replace("Volumen puesto: timbre ", "Volume della suoneria ")
                .replace("llamadas", "chiamate").replace("radio y voz", "radio e voce");
        if (result.startsWith("Volumen no válido: ")) return "Volume non valido. Controlla le impostazioni del volume.";
        if (result.startsWith("Ya tiene ") || result.startsWith("Su pantalla de inicio ya está llena ("))
            return "Non c’è spazio. Togli un pulsante personale prima di aggiungerne un altro.";
        for (String[] template : new String[][]{
            {"No se puede: ", " es imprescindible para el móvil.", "", " è necessaria per il telefono."},
            {"No se pudo ocultar ", ".", "Non posso nascondere ", "."},
            {"No se pudo abrir ", ".", "Non posso aprire ", "."},
            {"Abierta ", " en su móvil", "App aperta sul telefono: ", ""},
            {"Ocultada ", "", "App nascosta: ", ""},
            {"Visible y permitida ", "", "App visibile e autorizzata: ", ""},
            {"Botón «", "» puesto en inicio", "Pulsante «", "» aggiunto all’inizio"},
            {"Quitado el botón «", "»", "Pulsante «", "» rimosso"}
        }) {
            int from = template[0].length(), to = result.length() - template[1].length();
            if (from <= to && result.startsWith(template[0]) && result.endsWith(template[1]))
                return template[2] + result.substring(from, to) + template[3];
        }
        return result;
    }
}
