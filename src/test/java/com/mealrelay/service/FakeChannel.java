package com.mealrelay.service;

import com.mealrelay.service.notification.DeliveryException;
import com.mealrelay.service.notification.NotificationChannel;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/** A channel the test controls: it can fail a given number of times, fail for good, or throw, and it counts calls. */
public class FakeChannel implements NotificationChannel {

    private final AtomicInteger transientFailuresLeft = new AtomicInteger();
    private volatile boolean permanentFailure;
    private volatile boolean unexpectedError;
    private volatile long delayMillis;
    private final List<Long> calls = new CopyOnWriteArrayList<>();
    private final Map<Long, AtomicInteger> callsPerNotification = new ConcurrentHashMap<>();

    @Override
    public String name() {
        return "fake";
    }

    @Override
    public void deliver(Delivery delivery) throws DeliveryException {
        calls.add(delivery.notificationId());
        callsPerNotification.computeIfAbsent(delivery.notificationId(), id -> new AtomicInteger()).incrementAndGet();
        if (delayMillis > 0) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (unexpectedError) {
            throw new IllegalStateException("boom");
        }
        if (permanentFailure) {
            throw DeliveryException.permanentFailure("no such address", null);
        }
        if (transientFailuresLeft.getAndUpdate(n -> n > 0 ? n - 1 : 0) > 0) {
            throw DeliveryException.transientFailure("server busy", null);
        }
    }

    public void reset() {
        transientFailuresLeft.set(0);
        permanentFailure = false;
        unexpectedError = false;
        delayMillis = 0;
        calls.clear();
        callsPerNotification.clear();
    }

    public void failTransiently(int times) {
        transientFailuresLeft.set(times);
    }

    public void failPermanently() {
        permanentFailure = true;
    }

    public void throwUnexpectedErrors() {
        unexpectedError = true;
    }

    public void slowDown(long millis) {
        delayMillis = millis;
    }

    public int callCount() {
        return calls.size();
    }

    public int callsFor(Long notificationId) {
        AtomicInteger count = callsPerNotification.get(notificationId);
        return count == null ? 0 : count.get();
    }

    public int maxCallsForAnyNotification() {
        return callsPerNotification.values().stream().mapToInt(AtomicInteger::get).max().orElse(0);
    }
}
