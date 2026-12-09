package app.hogarlocal.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import app.hogarlocal.Home;
import app.hogarlocal.R;
import app.hogarlocal.ScheduleReceiver;
import app.hogarlocal.Scheduler;
import app.hogarlocal.model.Device;
import app.hogarlocal.model.Dp;
import app.hogarlocal.model.DpLogic;
import app.hogarlocal.proto.TuyaSession;
import app.hogarlocal.sched.Planner;
import app.hogarlocal.sched.Runner;
import app.hogarlocal.sched.Schedule;

/** Programación semanal de encendido y apagado; de un dispositivo o de todo el hogar. */
public final class ScheduleActivity extends Activity implements Home.Observer {
    private static final String[] DAY_LETTERS = {"M", "T", "W", "T", "F", "S", "S"};
    private static final String[] DAY_NAMES = {"Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"};

    private Home home;
    /** null = todas las reglas del hogar. */
    private Device device;
    private LinearLayout body;
    private String signature = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        home = Home.get(this);
        String id = getIntent().getStringExtra("id");
        if (id != null) {
            device = home.store.find(id);
            if (device == null) { finish(); return; }
        }
        LinearLayout root = Ui.column(this);
        root.setBackgroundColor(Ui.color(this, R.color.bg));
        Ui.fitSystemBars(root);

        LinearLayout bar = Ui.row(this);
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 4));
        ImageView back = Ui.icon(this, R.drawable.ic_back, R.color.text);
        back.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        back.setContentDescription("Back");
        Ui.clickable(back, v -> finish());
        bar.addView(back, Ui.lp(Ui.dp(this, 44), Ui.dp(this, 44)));
        LinearLayout tcol = Ui.column(this);
        tcol.setPadding(Ui.dp(this, 4), 0, 0, 0);
        tcol.addView(Ui.oneLine(Ui.text(this, "Schedules", 19, R.color.text, true)));
        if (device != null) tcol.addView(Ui.oneLine(Ui.text(this, device.name, 13, R.color.text2, false)));
        bar.addView(tcol, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView add = Ui.roundButton(this, R.drawable.ic_add, 40, "Add schedule");
        add.setBackground(Ui.pressable(this, Ui.color(this, R.color.accent), 20));
        add.setImageTintList(ColorStateList.valueOf(Ui.color(this, R.color.on_accent)));
        add.setOnClickListener(v -> addNew());
        bar.addView(add, Ui.lp(Ui.dp(this, 40), Ui.dp(this, 40)));
        root.addView(bar);

        ScrollView scroll = new ScrollView(this);
        body = Ui.column(this);
        body.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 24));
        scroll.addView(body);
        root.addView(scroll, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    @Override protected void onStart() {
        super.onStart();
        if (body == null) return;
        home.addObserver(this);
        signature = "";
        refresh();
    }

    @Override protected void onStop() {
        super.onStop();
        if (body == null) return;
        home.removeObserver(this);
    }

    @Override public void onHomeChanged() {
        if (device != null && home.store.find(device.id) != device) { finish(); return; }
        refresh();
    }

    private List<Schedule> list() {
        List<Schedule> out = device != null ? home.store.schedulesOf(device.id) : new ArrayList<>(home.store.schedules);
        // En la vista del hogar se agrupan por dispositivo (en el orden de la pantalla de inicio).
        out.sort((a, b) -> {
            int c = device != null ? 0 : Integer.compare(position(a.deviceId), position(b.deviceId));
            if (c == 0) c = Integer.compare(a.hour * 60 + a.minute, b.hour * 60 + b.minute);
            return c != 0 ? c : a.id.compareTo(b.id);
        });
        return out;
    }

    private int position(String deviceId) {
        for (int i = 0; i < home.store.devices.size(); i++) if (home.store.devices.get(i).id.equals(deviceId)) return i;
        return Integer.MAX_VALUE;
    }

    // ---- lista ----

    private void refresh() {
        List<Schedule> items = list();
        StringBuilder sig = new StringBuilder();
        sig.append(Scheduler.exactAllowed(this)).append(Scheduler.batteryRestricted(this));
        for (Schedule s : items) {
            sig.append(s.id).append(s.hour).append(s.minute).append(s.days).append(s.on).append(s.enabled)
                    .append(s.dps).append(s.lastRun).append(s.lastResult).append(';');
        }
        if (sig.toString().equals(signature)) return;
        signature = sig.toString();
        body.removeAllViews();

        body.addView(hint());
        if (items.isEmpty()) {
            TextView t = Ui.text(this, device != null
                    ? "No schedules. Tap + to turn this device on or off at a selected time and on selected days."
                    : "No schedules. Tap + to schedule weekly on/off commands for your devices.",
                    15, R.color.text2, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(this, 16), Ui.dp(this, 40), Ui.dp(this, 16), 0);
            body.addView(t);
            return;
        }
        String lastDevice = null;
        LinearLayout card = null;
        for (Schedule s : items) {
            Device d = home.store.find(s.deviceId);
            if (d == null) continue;
            if (device == null && !d.id.equals(lastDevice)) {
                // En la vista de todo el hogar se agrupan por dispositivo, en orden de hora.
                lastDevice = d.id;
                TextView h = Ui.text(this, d.name, 13, R.color.text2, true);
                h.setPadding(Ui.dp(this, 4), Ui.dp(this, 14), 0, Ui.dp(this, 8));
                body.addView(h);
                card = null;
            }
            if (card == null) {
                card = Ui.card(this);
                LinearLayout.LayoutParams lp = Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (device != null) lp.topMargin = Ui.dp(this, 12);
                body.addView(card, lp);
            } else {
                card.addView(Ui.divider(this));
            }
            card.addView(row(s, d));
        }
    }

    private View hint() {
        LinearLayout col = Ui.column(this);
        String text;
        boolean warn = false;
        if (!Scheduler.exactAllowed(this)) {
            text = "Android does not allow exact alarms for this app. Schedules may be delayed by several minutes. Tap to allow them.";
            warn = true;
        } else if (Scheduler.batteryRestricted(this)) {
            text = "To run schedules with the screen off, disable battery restrictions for this app (Battery → Unrestricted; on Xiaomi also enable Autostart). Tap to open settings.";
            warn = true;
        } else {
            text = "This phone executes schedules by connecting to the device over Wi-Fi at the specified time. It must be on and connected to your home network.";
        }
        TextView t = Ui.text(this, text, 13, warn ? R.color.text : R.color.text2, false);
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        t.setBackground(Ui.round(Ui.color(this, warn ? R.color.chip : R.color.bg), Ui.dp(this, 14)));
        col.addView(t);
        if (warn) {
            final boolean exact = !Scheduler.exactAllowed(this);
            t.setOnClickListener(v -> openSettings(exact));
        }
        return col;
    }

    private void openSettings(boolean exact) {
        Intent i;
        if (exact && android.os.Build.VERSION.SDK_INT >= 31) {
            i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + getPackageName()));
        } else {
            i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
        }
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            Actions.toast(this, "Open Settings → Apps → Tuya Local");
        }
    }

    private String time(int h, int m) {
        if (DateFormat.is24HourFormat(this)) return String.format("%02d:%02d", h, m);
        int h12 = h % 12 == 0 ? 12 : h % 12;
        return String.format("%d:%02d %s", h12, m, h < 12 ? "AM" : "PM");
    }

    private String keysText(Schedule s, Device d) {
        List<Dp> sw = DpLogic.switches(d);
        if (sw.size() <= 1 || s.dps.isEmpty() || s.dps.size() >= sw.size()) return "";
        List<String> names = new ArrayList<>();
        for (int i = 0; i < sw.size(); i++) if (s.dps.contains(sw.get(i).id)) names.add(DpLogic.label(sw.get(i), i, sw.size()));
        return " · " + String.join(", ", names);
    }

    static String resultText(String r) {
        switch (r) {
            case Runner.OK: return "completed";
            case Runner.UNCONFIRMED: return "sent, unconfirmed";
            case ScheduleReceiver.LATE: return "not sent: phone woke too late";
            case ScheduleReceiver.NO_KEY: return "failed: missing local key";
            case ScheduleReceiver.NO_DEVICE: return "failed: device no longer exists";
            case "sin_ip": return "failed: IP address unknown";
            case TuyaSession.ERR_KEY: return "failed: incorrect local key";
            case TuyaSession.ERR_NO_REPLY: return "failed: no response";
            case TuyaSession.ERR_UNREACHABLE: return "failed: offline (was the phone away from home?)";
            default: return "failed";
        }
    }

    private String whenText(long millis) {
        ZonedDateTime t = ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(millis), java.time.ZoneId.systemDefault());
        LocalDate today = LocalDate.now();
        String day;
        if (t.toLocalDate().equals(today)) day = "today";
        else if (t.toLocalDate().equals(today.minusDays(1))) day = "yesterday";
        else if (t.toLocalDate().equals(today.plusDays(1))) day = "tomorrow";
        else day = "on " + DAY_NAMES[t.getDayOfWeek().getValue() - 1] + " " + t.getDayOfMonth();
        return day + " " + time(t.getHour(), t.getMinute());
    }

    private View row(final Schedule s, final Device d) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12));
        r.setMinimumHeight(Ui.dp(this, 76));
        LinearLayout col = Ui.column(this);
        TextView t = Ui.text(this, time(s.hour, s.minute), 26, R.color.text, true);
        t.setAlpha(s.enabled ? 1f : 0.45f);
        col.addView(t);
        TextView what = Ui.text(this, (s.on ? "Turn on" : "Turn off") + " · " + Schedule.daysText(s.days) + keysText(s, d), 14,
                s.on ? R.color.accent : R.color.text2, false);
        what.setAlpha(s.enabled ? 1f : 0.6f);
        col.addView(what);
        String extra;
        if (!s.enabled) extra = "Disabled";
        else {
            ZonedDateTime next = Planner.next(s, ZonedDateTime.now());
            extra = next == null ? "" : "Next: " + whenText(next.toInstant().toEpochMilli());
        }
        if (s.lastRun > 0) extra += (extra.isEmpty() ? "" : "\n") + "Last: " + whenText(s.lastRun) + " · " + resultText(s.lastResult);
        if (!extra.isEmpty()) {
            TextView x = Ui.text(this, extra, 12, R.color.text2, false);
            x.setPadding(0, Ui.dp(this, 3), 0, 0);
            col.addView(x);
        }
        r.addView(col, Ui.lp(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Switch sw = new Switch(this);
        sw.setChecked(s.enabled);
        sw.setContentDescription("Enable schedule");
        sw.setOnCheckedChangeListener((v, checked) -> {
            if (s.enabled == checked) return;
            s.enabled = checked;
            saved();
        });
        r.addView(sw);
        Ui.clickable(r, v -> edit(s, d, false));
        r.setOnLongClickListener(v -> { confirmDelete(s); return true; });
        return r;
    }

    private void saved() {
        home.save();
        Scheduler.update(this);
        home.changed();
    }

    private void confirmDelete(final Schedule s) {
        new AlertDialog.Builder(this)
                .setTitle("Delete schedule")
                .setMessage(time(s.hour, s.minute) + " · " + (s.on ? "Turn on" : "Turn off") + " · " + Schedule.daysText(s.days))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (x, w) -> {
                    home.store.schedules.remove(s);
                    saved();
                })
                .show();
    }

    // ---- alta y edición ----

    private void addNew() {
        if (device != null) { newFor(device); return; }
        final List<Device> options = new ArrayList<>();
        for (Device d : home.store.devices) if (!DpLogic.switches(d).isEmpty()) options.add(d);
        if (options.isEmpty()) {
            Actions.toast(this, "No devices with switches yet");
            return;
        }
        String[] names = new String[options.size()];
        for (int i = 0; i < names.length; i++) {
            Device d = options.get(i);
            names[i] = d.room.isEmpty() ? d.name : d.name + " · " + d.room;
        }
        new AlertDialog.Builder(this)
                .setTitle("Which device?")
                .setItems(names, (x, which) -> newFor(options.get(which)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void newFor(Device d) {
        Schedule s = new Schedule();
        s.id = Schedule.newId();
        s.deviceId = d.id;
        Calendar c = Calendar.getInstance();
        c.add(Calendar.HOUR_OF_DAY, 1);
        s.hour = c.get(Calendar.HOUR_OF_DAY);
        s.minute = 0;
        edit(s, d, true);
    }

    /** Editor: hora, acción, días y teclas. Trabaja sobre una copia hasta pulsar «Guardar». */
    private void edit(final Schedule original, final Device d, final boolean isNew) {
        final int[] hm = {original.hour, original.minute};
        final boolean[] on = {original.on};
        final int[] days = {original.days};
        final List<Dp> sw = DpLogic.switches(d);

        LinearLayout col = Ui.column(this);
        final TextView clock = Ui.text(this, time(hm[0], hm[1]), 44, R.color.text, true);
        clock.setGravity(Gravity.CENTER);
        clock.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 4));
        clock.setBackground(Ui.pressable(this, Ui.color(this, R.color.chip), 16));
        clock.setContentDescription("Change time");
        clock.setOnClickListener(v -> new TimePickerDialog(this, (tp, h, m) -> {
            hm[0] = h;
            hm[1] = m;
            clock.setText(time(h, m));
        }, hm[0], hm[1], DateFormat.is24HourFormat(this)).show());
        col.addView(clock, Ui.lp(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 76)));

        col.addView(Actions.label(this, "Action"));
        LinearLayout act = Ui.row(this);
        final TextView bOn = pill("Turn on"), bOff = pill("Turn off");
        Runnable paintAct = () -> {
            paintPill(bOn, on[0]);
            paintPill(bOff, !on[0]);
        };
        bOn.setOnClickListener(v -> { on[0] = true; paintAct.run(); });
        bOff.setOnClickListener(v -> { on[0] = false; paintAct.run(); });
        LinearLayout.LayoutParams lp1 = Ui.lp(0, Ui.dp(this, 42), 1);
        LinearLayout.LayoutParams lp2 = Ui.lp(0, Ui.dp(this, 42), 1);
        lp2.leftMargin = Ui.dp(this, 10);
        act.addView(bOn, lp1);
        act.addView(bOff, lp2);
        paintAct.run();
        col.addView(act);

        col.addView(Actions.label(this, "Days"));
        LinearLayout dayRow = Ui.row(this);
        final List<TextView> dayViews = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            final int bit = 1 << i;
            TextView t = pill(DAY_LETTERS[i]);
            t.setContentDescription(DAY_NAMES[i]);
            t.setOnClickListener(v -> {
                days[0] ^= bit;
                paintPill((TextView) v, (days[0] & bit) != 0);
            });
            paintPill(t, (days[0] & bit) != 0);
            LinearLayout.LayoutParams lp = Ui.lp(0, Ui.dp(this, 40), 1);
            if (i > 0) lp.leftMargin = Ui.dp(this, 5);
            dayRow.addView(t, lp);
            dayViews.add(t);
        }
        col.addView(dayRow);
        LinearLayout quick = Ui.row(this);
        quick.setPadding(0, Ui.dp(this, 6), 0, 0);
        int[][] presets = {{Schedule.EVERY_DAY}, {Schedule.WEEKDAYS}, {Schedule.WEEKEND}};
        String[] presetNames = {"All", "Mon–Fri", "Sat–Sun"};
        for (int k = 0; k < 3; k++) {
            final int mask = presets[k][0];
            TextView q = Ui.text(this, presetNames[k], 13, R.color.accent, true);
            q.setPadding(Ui.dp(this, 4), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
            q.setOnClickListener(v -> {
                days[0] = mask;
                for (int i = 0; i < 7; i++) paintPill(dayViews.get(i), (mask & (1 << i)) != 0);
            });
            quick.addView(q);
        }
        col.addView(quick);

        final List<CheckBox> checks = new ArrayList<>();
        if (sw.size() > 1) {
            col.addView(Actions.label(this, "Switches"));
            for (int i = 0; i < sw.size(); i++) {
                CheckBox cb = new CheckBox(this);
                cb.setText(DpLogic.label(sw.get(i), i, sw.size()));
                cb.setTextColor(Ui.color(this, R.color.text));
                cb.setChecked(original.dps.isEmpty() || original.dps.contains(sw.get(i).id));
                col.addView(cb);
                checks.add(cb);
            }
        }

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(isNew ? "New schedule · " + d.name : "Schedule · " + d.name)
                .setView(wrap(col))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", null);
        if (!isNew) b.setNeutralButton("Delete", (x, w) -> confirmDelete(original));
        final AlertDialog dlg = b.create();
        dlg.setOnShowListener(x -> dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if ((days[0] & Schedule.EVERY_DAY) == 0) { Actions.toast(this, "Choose at least one day"); return; }
            List<String> chosen = new ArrayList<>();
            for (int i = 0; i < checks.size(); i++) if (checks.get(i).isChecked()) chosen.add(sw.get(i).id);
            if (!checks.isEmpty() && chosen.isEmpty()) { Actions.toast(this, "Choose at least one switch"); return; }
            original.hour = hm[0];
            original.minute = hm[1];
            original.on = on[0];
            original.days = days[0];
            original.dps.clear();
            if (chosen.size() < sw.size()) original.dps.addAll(chosen);
            original.enabled = true;
            if (isNew) home.store.schedules.add(original);
            saved();
            dlg.dismiss();
            ZonedDateTime next = Planner.next(original, ZonedDateTime.now());
            if (next != null) Actions.toast(this, "Next run: " + whenText(next.toInstant().toEpochMilli()));
        }));
        dlg.show();
    }

    private View wrap(View content) {
        ScrollView s = new ScrollView(this);
        s.addView(Ui.padded(this, content));
        return s;
    }

    private TextView pill(String text) {
        TextView t = Ui.text(this, text, 14, R.color.text, true);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private void paintPill(TextView t, boolean selected) {
        t.setBackground(Ui.pressable(this, Ui.color(this, selected ? R.color.accent : R.color.chip), 21));
        t.setTextColor(Ui.color(this, selected ? R.color.on_accent : R.color.text2));
        t.setSelected(selected);
    }
}
