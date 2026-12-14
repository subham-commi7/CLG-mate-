package com.clgmate.app;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public final class AlarmScheduler {
    private AlarmScheduler() { }

    public static void scheduleAll(Context context) {
        AppDb db = new AppDb(context);
        for (AppDb.ClassItem item : db.getAllClasses()) scheduleClass(context, item);
        db.close();
    }

    public static void scheduleClass(Context context, AppDb.ClassItem item) {
        if (item == null) return;
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pending = pendingIntent(context, item.id);
        manager.cancel(pending);
        android.content.SharedPreferences prefs = context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE);
        if (!prefs.getBoolean("reminders_enabled", true) || item.reminderMinutes <= 0) return;
        Calendar alarm = nextAlarm(item);
        if (alarm == null) return;
        long triggerAt = alarm.getTimeInMillis();
        if (Build.VERSION.SDK_INT >= 23) {
            if (Build.VERSION.SDK_INT >= 31 && !manager.canScheduleExactAlarms()) {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending);
            } else {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending);
            }
        } else {
            manager.setExact(AlarmManager.RTC_WAKEUP, triggerAt, pending);
        }
    }

    public static void cancel(Context context, long classId) {
        AlarmManager manager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        PendingIntent p = pendingIntent(context, classId);
        manager.cancel(p);
        p.cancel();
    }

    private static PendingIntent pendingIntent(Context context, long id) {
        Intent intent = new Intent(context, ReminderReceiver.class).putExtra("class_id", id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, (int) id, intent, flags);
    }

    private static Calendar nextAlarm(AppDb.ClassItem item) {
        try {
            String[] hm = item.startTime.split(":");
            int hour = Integer.parseInt(hm[0]);
            int minute = Integer.parseInt(hm[1]);
            Calendar now = Calendar.getInstance();
            Calendar target = Calendar.getInstance();
            if (item.dayOfWeek == 0) {
                if (item.specificDate == null) return null;
                Date date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(item.specificDate);
                if (date == null) return null;
                target.setTime(date);
                target.set(Calendar.HOUR_OF_DAY, hour);
                target.set(Calendar.MINUTE, minute);
                target.set(Calendar.SECOND, 0);
                target.set(Calendar.MILLISECOND, 0);
                target.add(Calendar.MINUTE, -item.reminderMinutes);
                return target.getTimeInMillis() > now.getTimeInMillis() ? target : null;
            }
            target.set(Calendar.HOUR_OF_DAY, hour);
            target.set(Calendar.MINUTE, minute);
            target.set(Calendar.SECOND, 0);
            target.set(Calendar.MILLISECOND, 0);
            int difference = (item.dayOfWeek - target.get(Calendar.DAY_OF_WEEK) + 7) % 7;
            target.add(Calendar.DAY_OF_YEAR, difference);
            target.add(Calendar.MINUTE, -item.reminderMinutes);
            if (target.getTimeInMillis() <= now.getTimeInMillis()) target.add(Calendar.DAY_OF_YEAR, 7);
            return target;
        } catch (Exception ignored) { return null; }
    }
}
