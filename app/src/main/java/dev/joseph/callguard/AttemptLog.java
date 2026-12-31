package dev.joseph.callguard;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

/** The opt-in log accepts only a fixed event type and a timestamp. */
final class AttemptLog {
    enum Kind {
        IN_CALL("Incoming call blocked"),
        OUT_CALL("Outgoing call blocked"),
        IN_TEXT("Incoming text filtered"),
        OUT_TEXT("Outgoing text blocked");
        final String title;

        Kind(String title) {
            this.title = title;
        }
    }

    static final class Event {
        final long time;
        final Kind kind;

        Event(long time, Kind kind) {
            this.time = time;
            this.kind = kind;
        }
    }

    private static final Object LOCK = new Object();
    private static final int JOB = 41704, LIMIT = 200;
    private final Context context;
    private final SharedPreferences prefs;

    AttemptLog(Context c) {
        context = c.getApplicationContext();
        prefs = context.getSharedPreferences("attempt_log_v1", Context.MODE_PRIVATE);
    }

    int days() {
        return prefs.getInt("days", 0);
    }

    void configure(int days) {
        if (days != 0 && days != 1 && days != 7 && days != 30)
            throw new IllegalArgumentException("Choose a listed retention period.");
        synchronized (LOCK) {
            JobScheduler jobs = context.getSystemService(JobScheduler.class);
            if (days > 0) {
                JobInfo job =
                        new JobInfo.Builder(JOB, new ComponentName(context, LogCleanup.class))
                                .setPeriodic(15 * 60_000L)
                                .setPersisted(true)
                                .build();
                if (jobs == null || jobs.schedule(job) != JobScheduler.RESULT_SUCCESS)
                    throw new IllegalStateException("Android could not schedule log cleanup.");
            }
            List<Event> kept =
                    days == 0
                            ? new ArrayList<>()
                            : read(Math.min(days, days()), System.currentTimeMillis());
            save(kept, days);
            if (days == 0 && jobs != null) jobs.cancel(JOB);
        }
    }

    void clear() {
        synchronized (LOCK) {
            save(new ArrayList<>(), days());
        }
    }

    void prune() {
        synchronized (LOCK) {
            if (days() > 0) events();
        }
    }

    List<Event> events() {
        synchronized (LOCK) {
            int days = days();
            List<Event> items = read(days, System.currentTimeMillis());
            String raw = encode(items);
            if (!raw.equals(prefs.getString("items", "[]"))) save(items, days);
            return items;
        }
    }

    static void record(Context c, Kind kind) {
        // Logging is best effort and must never change a transport decision.
        try {
            synchronized (LOCK) {
                AttemptLog log = new AttemptLog(c);
                int days = log.days();
                if (days == 0) return;
                long now = System.currentTimeMillis();
                List<Event> items = log.read(days, now);
                items.add(0, new Event(now, kind));
                if (items.size() > LIMIT) items.remove(items.size() - 1);
                log.save(items, days);
            }
        } catch (RuntimeException ignored) {
            /* Do not log sensitive transport context. */
        }
    }

    private List<Event> read(int days, long now) {
        List<Event> items = new ArrayList<>();
        if (days == 0) return items;
        try {
            JSONArray data = new JSONArray(prefs.getString("items", "[]"));
            for (int i = 0; i < data.length() && items.size() < LIMIT; i++) {
                JSONArray row = data.getJSONArray(i);
                long time = row.getLong(0);
                if (time <= now && time > now - days * 86400000L)
                    items.add(new Event(time, Kind.valueOf(row.getString(1))));
            }
            return items;
        } catch (JSONException | IllegalArgumentException ex) {
            throw new IllegalStateException("Attempt log unavailable. Clear it to start again.");
        }
    }

    private static String encode(List<Event> items) {
        JSONArray a = new JSONArray();
        for (Event e : items) a.put(new JSONArray().put(e.time).put(e.kind.name()));
        return a.toString();
    }

    private void save(List<Event> items, int days) {
        SharedPreferences.Editor edit = prefs.edit().putInt("days", days);
        if (items.isEmpty()) edit.remove("items");
        else edit.putString("items", encode(items));
        if (!edit.commit()) throw new IllegalStateException("Could not save log settings.");
    }
}
