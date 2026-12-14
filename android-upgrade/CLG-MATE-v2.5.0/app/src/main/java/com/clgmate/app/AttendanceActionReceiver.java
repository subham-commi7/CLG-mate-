package com.clgmate.app;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

public class AttendanceActionReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        long classId = intent.getLongExtra("class_id", -1);
        String date = intent.getStringExtra("selected_date");
        int status = intent.getIntExtra("status", 0);
        if (classId <= 0 || date == null || status < AppDb.ATTENDED || status > AppDb.OFF) return;
        AppDb db = new AppDb(context);
        AppDb.ClassItem item = db.getClassById(classId);
        if (item == null || db.getHolidayKind(date) != null || db.isClassCancelled(date, classId)) { db.close(); return; }
        db.setStatus(date, classId, status);
        db.close();
        NotificationManager manager = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        manager.cancel((int) classId);
        ReminderReceiver.createChannel(context);
        String label = status == AppDb.ATTENDED ? "Attended" : status == AppDb.MISSED ? "Not attended" : "Officially off";
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(context, ReminderReceiver.CHANNEL_ID)
                : new Notification.Builder(context);
        builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("CLG MATE • Attendance saved")
                .setContentText(item.subject + " — " + label)
                .setAutoCancel(true);
        manager.notify((int) classId, builder.build());
    }
}
