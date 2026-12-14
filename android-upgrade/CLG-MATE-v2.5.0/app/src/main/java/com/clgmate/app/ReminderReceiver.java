package com.clgmate.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class ReminderReceiver extends BroadcastReceiver {
    public static final String CHANNEL_ID = "clg_mate_class_reminders";

    @Override public void onReceive(Context context, Intent intent) {
        long id = intent.getLongExtra("class_id", -1);
        AppDb db = new AppDb(context);
        AppDb.ClassItem item = db.getClassById(id);
        if (item == null) { db.close(); return; }
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        boolean weekly = item.dayOfWeek != 0;
        boolean dateMatches = weekly || today.equals(item.specificDate);
        boolean suppressed = db.getHolidayKind(today) != null || db.isClassCancelled(today, item.id);
        android.content.SharedPreferences prefs = context.getSharedPreferences("clg_mate_preferences", Context.MODE_PRIVATE);
        boolean enabled = prefs.getBoolean("reminders_enabled", true);
        if (enabled && dateMatches && !suppressed) showNotification(context, item, today, prefs.getBoolean("attendance_prompt_enabled", true), prefs.getBoolean("reminder_vibration", true));
        db.close();
        if (weekly) AlarmScheduler.scheduleClass(context, item);
    }

    public static void createChannel(Context context) {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Class reminders & attendance", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("Upcoming class reminders and quick attendance actions");
            channel.enableVibration(true);
            channel.setLightColor(Color.CYAN);
            channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
            manager.createNotificationChannel(channel);
        }
    }

    private void showNotification(Context context, AppDb.ClassItem item, String date, boolean promptEnabled, boolean vibration) {
        createChannel(context);
        String title = promptEnabled ? "Attendance check • " + item.subject : "Class coming up • " + item.subject;
        StringBuilder body = new StringBuilder("Starts at ").append(item.startTime);
        if (item.teacher != null && !item.teacher.trim().isEmpty()) body.append(" • ").append(item.teacher);
        if (item.room != null && !item.room.trim().isEmpty()) body.append(" • Room ").append(item.room);
        if (promptEnabled) body.append("\nWill you attend? Choose an attendance status below.");

        Intent open = new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("selected_date", date);
        if (promptEnabled) open.putExtra("prompt_class_id", item.id);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent content = PendingIntent.getActivity(context, (int) (item.id + 81000), open, flags);
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(context, CHANNEL_ID) : new Notification.Builder(context);
        builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(body.toString())
                .setStyle(new Notification.BigTextStyle().bigText(body.toString()))
                .setContentIntent(content).setAutoCancel(true).setCategory(Notification.CATEGORY_REMINDER)
                .setPriority(Notification.PRIORITY_HIGH).setVisibility(Notification.VISIBILITY_PRIVATE);
        if (vibration) builder.setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE);
        else builder.setDefaults(Notification.DEFAULT_SOUND);
        if (promptEnabled) {
            builder.addAction(new Notification.Action.Builder(android.R.drawable.checkbox_on_background, "Attended", action(context, item.id, date, AppDb.ATTENDED)).build());
            builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_delete, "Not attended", action(context, item.id, date, AppDb.MISSED)).build());
            builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel, "Officially off", action(context, item.id, date, AppDb.OFF)).build());
        }
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        manager.notify((int) item.id, builder.build());
    }

    private PendingIntent action(Context context, long id, String date, int status) {
        Intent intent = new Intent(context, AttendanceActionReceiver.class)
                .putExtra("class_id", id).putExtra("selected_date", date).putExtra("status", status);
        int request = (int) ((id * 4 + status) & 0x7fffffff);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) flags |= PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(context, request, intent, flags);
    }
}
