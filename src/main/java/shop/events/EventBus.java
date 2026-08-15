package shop.events;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class EventBus {

    public static final String TOPIC_ORDERS = "orders";

    private final Map<String, List<Consumer<ShopEvent>>> subscribers = new ConcurrentHashMap<>();
    private final Deque<ShopEvent> log = new ArrayDeque<>();
    private final int logCapacity;

    public EventBus(int logCapacity) {
        this.logCapacity = logCapacity;
    }

    public void subscribe(String topic, Consumer<ShopEvent> listener) {
        subscribers.computeIfAbsent(topic, k -> new ArrayList<>()).add(listener);
    }

    public void publish(String topic, ShopEvent event) {
        synchronized (log) {
            log.addLast(event);
            while (log.size() > logCapacity) {
                log.removeFirst();
            }
        }
        List<Consumer<ShopEvent>> topicSubs = subscribers.get(topic);
        if (topicSubs == null) {
            return;
        }
        for (Consumer<ShopEvent> sub : topicSubs) {
            try {
                sub.accept(event);
            } catch (RuntimeException ignored) {
            }
        }
    }

    public List<ShopEvent> recentEvents() {
        synchronized (log) {
            return List.copyOf(log);
        }
    }
}
