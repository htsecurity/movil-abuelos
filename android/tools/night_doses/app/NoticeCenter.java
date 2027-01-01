package org.abueloos.os;

import android.content.Context;

import java.util.Collections;
import java.util.List;

public final class NoticeCenter {
    public static final class NoticeItem {}

    static String titleCase(String name) {
        return name;
    }

    public static List<NoticeItem> expiredHistory(Context c) {
        return Collections.emptyList();
    }
}
