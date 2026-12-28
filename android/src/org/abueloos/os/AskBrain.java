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
    enum Action { NONE, CALL, HELP_BUTTONS, WHERE_BUTTONS, PICK_CONTACT, TORCH_ON, TORCH_OFF, OPEN_RADIO, REPEAT }

    static final class Answer {
        final String text;
        final Action action;
        /** Contacts for the action: CALL uses the first; buttons show up to two. */
        final List<AbueloStore.ContactItem> people;
        /** The forecast behind a weather answer (icon and temperature on the card), else null. */
        final AskForecast.Day weather;
        /** True when weather is tomorrow's (the card then shows the maximum). */
        final boolean tomorrow;

        Answer(String text, Action action, List<AbueloStore.ContactItem> people) {
            this(text, action, people, null, false);
        }

        private Answer(String text, Action action, List<AbueloStore.ContactItem> people, AskForecast.Day weather,
                       boolean tomorrow) {
            this.text = text;
            this.action = action;
            this.people = people;
            this.weather = weather;
            this.tomorrow = tomorrow;
        }

        static Answer say(String text) {
            return new Answer(text, Action.NONE, new ArrayList<>());
        }

        static Answer weather(String text, AskForecast.Day day, boolean tomorrow) {
            return new Answer(text, Action.NONE, new ArrayList<>(), day, tomorrow);
        }
    }

    private AskBrain() {}

    /** Contacts that can be called, in the family's order (the first is «contact 1»). */
    static List<AbueloStore.ContactItem> callable(Context c) {
        List<AbueloStore.ContactItem> out = new ArrayList<>();
        for (AbueloStore.ContactItem p : AbueloStore.contacts(c)) if (!p.phone.trim().isEmpty()) out.add(p);
        return out;
    }

    static AskIntents.Match understand(Context c, String utterance) {
        List<AskIntents.Person> people = new ArrayList<>();
        List<AbueloStore.ContactItem> list = callable(c);
        for (int i = 0; i < list.size(); i++) {
            people.add(new AskIntents.Person(i, list.get(i).name, list.get(i).relation));
        }
        return AskIntents.match(utterance, people);
    }

    /** The first of several recognizer guesses that means something, else the first one. */
    static String bestGuess(Context c, List<String> guesses) {
        for (String g : guesses) {
            if (understand(c, g).kind != AskIntents.Kind.UNKNOWN) return g;
        }
        return guesses.isEmpty() ? "" : guesses.get(0);
    }

    static Answer answer(Context c, String utterance) {
        AskIntents.Match m = understand(c, utterance);
        AskSafety.report(c, m, utterance);
        List<AbueloStore.ContactItem> people = callable(c);
        LocalDateTime now = LocalDateTime.now(AskForecast.MADRID);
        String name = AbueloStore.greetingName(c);
        switch (m.kind) {
            case HELP:
                return help(people, m.contactIndex);
            case WHERE:
                return where(c, people);
            case CALL:
                AbueloStore.ContactItem who = people.get(m.contactIndex);
                return new Answer(AppText.get(R.string.calling) + who.name + AppText.get(R.string.cancel_red), Action.CALL,
                        single(who));
            case CALL_WHO:
                if (people.isEmpty()) return Answer.say(AppText.get(R.string.no_contacts));
                return new Answer(AppText.get(R.string.who_call), Action.PICK_CONTACT, firstTwo(people));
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
                return Answer.say(AskSayings.pills(todaysPills(c, now.toLocalDate()), now));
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
                return Answer.say(summary(c, now, name));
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
                return Answer.say(AskSayings.fallback());
        }
    }

    // ---- Pieces ----

    private static Answer help(List<AbueloStore.ContactItem> people, int named) {
        List<AbueloStore.ContactItem> buttons = new ArrayList<>();
        if (named >= 0) buttons.add(people.get(named));
        else if (!people.isEmpty()) buttons.add(people.get(0));
        String prompt = buttons.isEmpty() ? AppText.get(R.string.help_line)
                : AppText.get(R.string.help_with_name, buttons.get(0).name);
        return new Answer(prompt,
                Action.HELP_BUTTONS, buttons);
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
    static String summary(Context c, LocalDateTime now, String name) {
        StringBuilder sb = new StringBuilder(AskSayings.greeting(now.getHour()))
                .append(name.isEmpty() ? "" : ", " + name).append(". ")
                .append(AskSayings.spokenDate(now.toLocalDate())).append(' ');
        AskLocation.Spot s = AskLocation.best(c);
        if (s != null) {
            String w = AskForecast.oneLine(AskWeather.day(s.lat, s.lon, false));
            if (!w.isEmpty()) sb.append(w).append(' ');
        }
        List<AskSayings.Pill> pills = todaysPills(c, now.toLocalDate());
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

    static List<AskSayings.Pill> todaysPills(Context c, LocalDate today) {
        String iso = today.toString();
        List<AskSayings.Pill> out = new ArrayList<>();
        for (AbueloStore.ReminderItem r : AbueloStore.reminders(c)) {
            if (r.isOneDayOnly() && !iso.equals(r.dateIso)) continue;
            String[] hm = r.timeHm.split(":");
            try {
                out.add(new AskSayings.Pill(Integer.parseInt(hm[0].trim()), Integer.parseInt(hm[1].trim()),
                        r.title, iso.equals(r.confirmedDate), r.fastingAlert));
            } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
                // a reminder without a readable time is skipped rather than said wrong
            }
        }
        out.sort(Comparator.comparingInt(p -> p.hour * 60 + p.minute));
        return out;
    }

    private static List<AskSayings.Notice> notices(Context c) {
        List<AskSayings.Notice> out = new ArrayList<>();
        for (NoticeCenter.NoticeItem n : NoticeCenter.pendingNotices(c)) {
            if (n.isEvent()) continue; // said apart, from her agenda
            out.add(new AskSayings.Notice(n.isMissedCall(), whoSaid(c, n), n.timeHm(), n.count, n.body));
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

    private static List<AbueloStore.ContactItem> single(AbueloStore.ContactItem p) {
        List<AbueloStore.ContactItem> l = new ArrayList<>();
        l.add(p);
        return l;
    }

    private static List<AbueloStore.ContactItem> firstTwo(List<AbueloStore.ContactItem> people) {
        return new ArrayList<>(people.subList(0, Math.min(2, people.size())));
    }
}
