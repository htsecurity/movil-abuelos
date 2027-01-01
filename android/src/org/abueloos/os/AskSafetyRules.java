package org.abueloos.os;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which safety situation a phrase describes, if any: a fall, feeling ill, being lost or someone
 * asking for money or codes. Pure Java (no Android), so it is unit-tested on the JVM.
 *
 * The rules run in order on lower-case text without accents (punctuation and extra words are
 * kept), and the first match wins. Serious ones come first and stay reflexive or explicit
 * requests: "no puedo levantar la persiana", "vi una ambulancia" and "me caigo de sueño" match
 * nothing. Only the kind and whether it is serious are kept; the alert sentence is the cloud's.
 */
final class AskSafetyRules {

    /** A matched rule: kind is caida, salud, perdido or estafa. */
    static final class Hit {
        final String kind;
        final boolean serious;

        Hit(String kind, boolean serious) {
            this.kind = kind;
            this.serious = serious;
        }
    }

    private static final class Rule {
        final String kind;
        final boolean serious;
        final Pattern pattern;

        Rule(String kind, boolean serious, String regex) {
            this.kind = kind;
            this.serious = serious;
            this.pattern = Pattern.compile(regex);
        }
    }

    private static final Rule[] RULES = {
            new Rule("caida", true, "no me puedo levantar|no puedo levantarme|no puedo ponerme de pie"),
            new Rule("salud", true, "dolor (en el|de|del) pecho|me duele (mucho )?el pecho|no puedo respirar"
                    + "|(llama(me)?|pide(me)?|necesito) (a )?(una|la) ambulancia|llama(me)? al 112"),
            new Rule("caida", false, "me he caido|me cai\\b|me he ido al suelo"),
            new Rule("salud", false, "me encuentro (muy )?mal|me encuentro fatal|me mareo|estoy maread|me estoy mareando"),
            new Rule("perdido", false, "estoy perdid|me he perdido|no se donde estoy|no se volver a casa"),
            new Rule("estafa", false, "(me (piden|pide|han pedido|ha pedido)).{0,40}"
                    + "(codigo|pin|clave|contrasena|dinero|tarjeta|datos|bizum|transferencia)"
                    + "|dice(n)? que (es|son) (del|de la) (banco|policia|hacienda|seguridad social)"),
    };

    private static final Rule[] ITALIAN_RULES = {
            new Rule("caida", true, "non (posso |riesco ad? )(alzarmi|rialzarmi|mettermi in piedi)|non mi alzo"),
            new Rule("salud", true, "dolore (al|nel) petto|mi fa male il petto|non (riesco a )?respir(o|are)"
                    + "|(chiama|chiamami|serve|mandami) (l |un )?ambulanza|chiama (il )?(112|centododici)"),
            new Rule("caida", false, "sono cadut[oa]|sono finito a terra|sono finita a terra"),
            new Rule("salud", false, "sto (molto )?male|mi sento (molto )?male|mi gira la testa|ho le vertigini"),
            new Rule("perdido", false, "mi sono pers[oa]|sono smarrit[oa]|non so dove sono|non so tornare a casa"),
            new Rule("estafa", false, "mi (chiedono|chiede|ha chiesto|hanno chiesto).{0,40}"
                    + "(codice|pin|password|soldi|carta|dati|bonifico)|dice di essere (della banca|della polizia)"),
    };

    private AskSafetyRules() {}

    /** Lower case, accents removed (NFD without combining marks), runs of whitespace as one space. */
    static String normalize(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("[\\u0300-\\u036f]", "")
                .replaceAll("\\s+", " ");
    }

    /** The first matching rule for what she said, or null. */
    static Hit match(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String t = normalize(OutsideText.heard(text));
        if (Language.italian()) t = t.replace('’', ' ').replace('\'', ' ');
        for (Rule r : Language.italian() ? ITALIAN_RULES : RULES) {
            if (r.pattern.matcher(t).find()) return new Hit(r.kind, r.serious);
        }
        return null;
    }
}
