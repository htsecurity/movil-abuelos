package org.abueloos.os;

import android.content.Context;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * PREGUNTAR: answers on the phone itself, without spending anything.
 * Matching and sentences live in the pure classes; this one gathers the phone's data (contacts,
 * medicines, notices, battery, position) and the free web data (weather, news). Every method
 * here may touch the network: call it off the main thread.
 */
final class AskBrain {

    /** What the screen does after saying the text. */
    enum Action { NONE, MISSED, CALL, HELP_BUTTONS, WHERE_BUTTONS, PICK_CONTACT, TORCH_ON, TORCH_OFF, OPEN_RADIO, REPEAT, MEDS }

    static final class Answer {
        final String text;
        final Action action;
        /** Contacts for the action: CALL uses the first; buttons show up to two. */
        final List<AbueloStore.ContactItem> people;
        /** PICK_CONTACT and help: the keys, each with one of those people, and whether LLAMAR needs its own. Null without a call. */
        final AskChoices choices;
        /** The forecast behind a weather answer (icon and temperature on the card), else null. */
        final AskForecast.Day weather;
        /** True when weather is tomorrow's (the card then shows the maximum). */
        final boolean tomorrow;

        Answer(String text, Action action, List<AbueloStore.ContactItem> people) {
            this(text, action, people, null, null, false);
        }

        private Answer(String text, Action action, List<AbueloStore.ContactItem> people, AskChoices choices,
                       AskForecast.Day weather, boolean tomorrow) {
            this.text = text;
            this.action = action;
            this.people = people;
            this.choices = choices;
            this.weather = weather;
            this.tomorrow = tomorrow;
        }

        static Answer say(String text) {
            return new Answer(text, Action.NONE, new ArrayList<>());
        }

        /** Not an answer: what to say when she was not understood (AskMisses counts them). */
        static Answer missed(String text) {
            return new Answer(text, Action.MISSED, new ArrayList<>());
        }

        static Answer weather(String text, AskForecast.Day day, boolean tomorrow) {
            return new Answer(text, Action.NONE, new ArrayList<>(), null, day, tomorrow);
        }
    }

    private AskBrain() {}

    /** Contacts that can be called, in the family's order (the first is «contact 1»). */
    static List<AbueloStore.ContactItem> callable(Context c) {
        List<AbueloStore.ContactItem> out = new ArrayList<>();
        for (AbueloStore.ContactItem p : AbueloStore.contacts(c)) if (!p.phone.trim().isEmpty()) out.add(p);
        return out;
    }

    /** The answer points into this very list: read again, a sync could have moved somebody else there. */
    private static List<AskIntents.Person> named(List<AbueloStore.ContactItem> list) {
        List<AskIntents.Person> people = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            people.add(new AskIntents.Person(i, list.get(i).name, list.get(i).relation));
        }
        return people;
    }

    /** @param guesses what she said, as the recognizer may have heard it: the likeliest first */
    static Answer answer(Context c, List<String> guesses, AskChoices.Room room) {
        List<AbueloStore.ContactItem> people = callable(c);
        List<AskIntents.Person> named = named(people);
        String utterance = AskIntents.bestGuess(guesses, named);
        AskIntents.Match m = AskIntents.match(utterance, guesses, named);
        AskSafety.report(c, m, utterance);
        long at = System.currentTimeMillis();
        LocalDateTime now = PhoneZone.at(at);
        String name = AbueloStore.greetingName(c);
        switch (m.kind) {
            case HELP:
            case CALL:
            case CALL_WHO:
            case CALL_OFF:
                return aboutCall(people, AskChoices.of(m, named, room));
            case WHERE:
                return where(c, people);
            case TORCH_ON:
                return AskDevice.setTorch(c, true)
                        ? new Answer(AppText.get(R.string.torch_on), Action.TORCH_ON,
                                new ArrayList<>())
                        : Answer.say(AppText.get(R.string.torch_blocked));
            case TORCH_OFF:
                AskDevice.setTorch(c, false);
                return new Answer(AppText.get(R.string.torch_off), Action.TORCH_OFF, new ArrayList<>());
            case REPEAT:
                return new Answer("", Action.REPEAT, new ArrayList<>());
            case MEDS:
                return new Answer(medicines(c), Action.MEDS, new ArrayList<>());
            case MESSAGES:
                return Answer.say(withAgendaToday(c, AskSayings.notices(notices(c), 2), LocalDate.now()));
            case AGENDA:
                return Answer.say(agenda(c, m.dayAhead, m.weekday, eventPart(m.part), LocalDate.now(),
                        LocalTime.now()));
            case WEATHER:
                return weatherAnswer(c, m.tomorrow);
            case NEWS:
                return Answer.say(AskNews.spoken());
            case SUMMARY:
                return Answer.say(summary(c, at, name));
            case TIME_AND_DATE:
                return Answer.say(AskSayings.spokenTime(now.getHour(), now.getMinute()) + " "
                        + AskSayings.spokenDate(now.toLocalDate()));
            case TIME:
                return Answer.say(AskSayings.spokenTime(now.getHour(), now.getMinute()));
            case DATE:
                return Answer.say(AskSayings.spokenDate(now.toLocalDate()));
            case BATTERY:
                return Answer.say(battery(c));
            case RADIO:
                return new Answer(AppText.get(R.string.radio_choose), Action.OPEN_RADIO,
                        new ArrayList<>());
            case CAPABILITIES:
                return Answer.say(AskSayings.capabilities(name));
            case THANKS:
                return Answer.say(AppText.get(R.string.welcome) + (name.isEmpty() ? "" : ", " + name) + AppText.get(R.string.here));
            case GREETING:
                return Answer.say(AskSayings.greeting(now.getHour()) + (name.isEmpty() ? "" : ", " + name)
                        + AppText.get(R.string.greeting));
            default:
                return Answer.missed(AskSayings.fallback());
        }
    }

    // ---- Pieces ----

    /** AskChoices decided who and what; here it only gets its contacts and its words. */
    private static Answer aboutCall(List<AbueloStore.ContactItem> people, AskChoices choices) {
        List<AbueloStore.ContactItem> shown = new ArrayList<>();
        for (int i : choices.shown) shown.add(people.get(i));
        return new Answer(callText(choices), callAction(choices.step), shown, choices, null, false);
    }

    private static Action callAction(AskChoices.Step step) {
        switch (step) {
            case COUNTDOWN: return Action.CALL;
            case ASK: return Action.PICK_CONTACT;
            case HELP: return Action.HELP_BUTTONS;
            default: return Action.NONE;
        }
    }

    private static String callText(AskChoices choices) {
        Object[] names = choices.names.toArray();
        switch (choices.say) {
            case CALLING: return AppText.get(R.string.calling) + names[0] + AppText.get(R.string.cancel_red);
            case NO_CONTACTS: return AppText.get(R.string.no_contacts);
            case LIST: return AppText.get(R.string.ask_who_list);
            case ONE: return AppText.get(R.string.ask_who_one, names);
            case TWO: return AppText.get(R.string.ask_who_two, names);
            case MANY: return AppText.get(R.string.ask_who_many);
            case HELP: return AppText.get(R.string.help_line);
            case HELP_NAMED: return AppText.get(R.string.help_with_name, names);
            case HELP_TWO: return AppText.get(R.string.help_with_two, names);
            default: return AppText.get(R.string.ask_call_off);
        }
    }

    private static Answer where(Context c, List<AbueloStore.ContactItem> people) {
        AskLocation.Spot spot = AskLocation.recent(c);
        String place = AskLocation.describe(c, spot);
        String text = place != null ? place : AppText.get(noPlace(c, spot));
        if (!people.isEmpty()) text += AppText.get(R.string.offer_call) + people.get(0).name + ".";
        return new Answer(text, Action.WHERE_BUTTONS, firstTwo(people));
    }

    /** Only says the family can see her when it is shared and there is a recent position. */
    private static int noPlace(Context c, AskLocation.Spot spot) {
        if (!LocationConsent.allowed(c)) return R.string.where_location_off;
        return spot != null && LocationConsent.sharing(c) ? R.string.no_street : R.string.where_unknown;
    }

    static Answer weatherAnswer(Context c, boolean tomorrow) {
        AskLocation.Spot s = AskLocation.best(c);
        if (s == null) {
            return Answer.say(AppText.get(R.string.weather_needs_location));
        }
        AskForecast.Day day = AskWeather.day(s.lat, s.lon, tomorrow);
        return Answer.weather(AskForecast.spoken(day, tomorrow, ""), day, tomorrow);
    }

    private static String battery(Context c) {
        int pct = AbueloCoreService.currentBatteryPercent(c);
        if (AbueloCoreService.isCharging(c)) return AppText.get(R.string.charging) + pct + AppText.get(R.string.charging_tail);
        if (pct >= 0 && pct <= StatusCenter.BATTERY_LOW) return AppText.get(R.string.low_battery) + pct + AppText.get(R.string.low_battery_tail);
        return AppText.get(R.string.battery_good) + pct + AppText.get(R.string.battery_tail);
    }

    /** Greeting, day and holiday, weather in one line, today's medicines, pending notices, offer of news. */
    static String summary(Context c, long at, String name) {
        LocalDateTime now = PhoneZone.at(at);
        StringBuilder sb = new StringBuilder(AskSayings.greeting(now.getHour()))
                .append(name.isEmpty() ? "" : ", " + name).append(". ")
                .append(AskSayings.spokenDate(now.toLocalDate())).append(' ');
        AskLocation.Spot s = AskLocation.best(c);
        if (s != null) {
            String w = AskForecast.oneLine(AskWeather.day(s.lat, s.lon, false));
            if (!w.isEmpty()) sb.append(w).append(' ');
        }
        List<AskSayings.Pill> pills = pills(c, at);
        if (!pills.isEmpty()) sb.append(AskSayings.pills(pills, now)).append(' ');
        String n = AskSayings.noticesShort(notices(c));
        if (!n.isEmpty()) sb.append(n).append(' ');
        String agenda = EventSayings.messagesTail(EventScheduler.eventsOn(c, LocalDate.now()), LocalDate.now(),
                java.time.ZoneId.systemDefault());
        if (!agenda.isEmpty()) sb.append(agenda).append(' ');
        return sb.append(AppText.get(R.string.offer_news)).toString();
    }

    /**
     * «¿Qué tengo mañana?», «¿… el jueves?», «¿… hoy?»: that day's events, only those of one part of
     * it for «esta tarde», «mañana por la noche» (part: EventRules.PART_*, 0 for the whole day);
     * anything else: the next 7 days from today (AskIntents.Match: dayAhead, weekday, part).
     */
    static String agenda(Context c, int dayAhead, int weekday, int part, LocalDate today, LocalTime now) {
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        LocalDate day = agendaDay(dayAhead, weekday, today);
        if (day == null) return EventSayings.forWeek(EventScheduler.eventsFrom(c, today, 7), today, zone);
        if (part == 0) return EventSayings.forDay(EventScheduler.eventsOn(c, day), day, today, zone);
        return EventSayings.forPart(EventScheduler.eventsOn(c, day), EventScheduler.eventsOn(c, day.plusDays(1)), day,
                today, part, now, zone);
    }

    /** AskIntents.PART_* as EventRules.PART_* (0: the whole day). */
    static int eventPart(int askPart) {
        switch (askPart) {
            case AskIntents.PART_MORNING: return EventRules.PART_MORNING;
            case AskIntents.PART_AFTERNOON: return EventRules.PART_AFTERNOON;
            case AskIntents.PART_NIGHT: return EventRules.PART_NIGHT;
            default: return 0;
        }
    }

    /** The day asked about (a weekday is the next one, today included), or null for the week. */
    static LocalDate agendaDay(int dayAhead, int weekday, LocalDate today) {
        if (weekday >= 1 && weekday <= 7) {
            return today.plusDays(((weekday - today.getDayOfWeek().getValue()) + 7) % 7);
        }
        return dayAhead >= 0 ? today.plusDays(dayAhead) : null;
    }

    /** The answer about calls and messages, then today's events (her agenda's cards are not messages). */
    private static String withAgendaToday(Context c, String said, LocalDate today) {
        String agenda = EventSayings.messagesTail(EventScheduler.eventsOn(c, today), today,
                java.time.ZoneId.systemDefault());
        return agenda.isEmpty() ? said : said + " " + agenda;
    }

    /** What she is told of her medicines at this moment. */
    static String medicines(Context c) {
        long at = System.currentTimeMillis();
        return AskSayings.pills(pills(c, at), PhoneZone.at(at));
    }

    /** Today's and, after midnight, last night's: each of the day its reminder asks about. */
    static List<AskSayings.Pill> pills(Context c, long at) {
        String today = PhoneZone.at(at).toLocalDate().toString();
        List<AskSayings.Pill> out = new ArrayList<>();
        for (AbueloStore.ReminderItem r : AbueloStore.reminders(c)) {
            String day = ReminderScheduler.dayTold(c, r, at);
            if (r.isOneDayOnly() && !day.equals(r.dateIso)) continue;
            int mins = OutsideText.minutes(r.timeHm);
            if (mins < 0) continue; // a reminder without a readable time is skipped rather than said wrong
            out.add(new AskSayings.Pill(mins / 60, mins % 60, r.title, ReminderScheduler.isTaken(r, day),
                    r.fastingAlert, !day.equals(today)));
        }
        out.sort(Comparator.comparingInt(AskSayings.Pill::minutes));
        return out;
    }

    private static List<AskSayings.Notice> notices(Context c) {
        List<AskSayings.Notice> out = new ArrayList<>();
        for (NoticeCenter.NoticeItem n : NoticeCenter.pendingNotices(c)) {
            if (n.isEvent()) continue; // said apart, from her agenda
            out.add(new AskSayings.Notice(n.isMissedCall(), whoSaid(c, n), n.timeHm(), n.count, n.body, n.isOnlyLink(c)));
        }
        return out;
    }

    /** A stranger chooses the name WhatsApp shows («~Marta»), and anyone names a group: neither is said as a person of hers. */
    private static String whoSaid(Context c, NoticeCenter.NoticeItem n) {
        if (!n.isWhatsApp()) return n.senderName;
        String name = NoticeCenter.senderLabel(c, n);
        if (n.isWhatsAppGroup()) return Language.pick("alguien en el grupo ", "qualcuno nel gruppo ") + name;
        return NoticeCenter.isUnknownSender(c, n) ? Language.pick("alguien que no conoces", "qualcuno che non conosci") : name;
    }

    private static List<AbueloStore.ContactItem> firstTwo(List<AbueloStore.ContactItem> people) {
        return new ArrayList<>(people.subList(0, Math.min(2, people.size())));
    }
}
