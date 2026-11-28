package com.hospital.concurrent;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.atomic.AtomicLong;

public class ActivityLog {

    public record ActivityEvent(
            long id,
            String time,
            String source,
            String category,
            String message
    ) {
    }

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
    private static final int MAX_EVENTS = 100;

    private final Deque<ActivityEvent> events = new ConcurrentLinkedDeque<>();
    private final AtomicLong sequence = new AtomicLong(0);

    public void record(String source, String category, String message) {
        long id = sequence.incrementAndGet();
        String time = LocalTime.now().format(TIME_FMT);
        events.addFirst(new ActivityEvent(id, time, source, category, message));
        while (events.size() > MAX_EVENTS) {
            events.pollLast();
        }
    }

    public List<ActivityEvent> getRecent(int limit) {
        List<ActivityEvent> result = new ArrayList<>();
        for (ActivityEvent event : events) {
            result.add(event);
            if (result.size() >= limit) {
                break;
            }
        }
        return result;
    }

    public void clear() {
        events.clear();
    }
}
