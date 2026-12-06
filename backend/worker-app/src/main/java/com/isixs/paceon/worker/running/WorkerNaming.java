package com.isixs.paceon.worker.running;

/** Topic and consumer group prefixes of one deployment environment. */
public record WorkerNaming(String topicPrefix, String groupPrefix) {
    public WorkerNaming {
        if (topicPrefix.isBlank() || groupPrefix.isBlank()) {
            throw new IllegalArgumentException("Worker naming requires a topic and a group prefix");
        }
    }

    /** Refuse a topic or group that belongs to another environment. */
    public void verify(String topic, String group) {
        if (!topic.startsWith(topicPrefix) || !group.startsWith(groupPrefix)) {
            throw new IllegalArgumentException(
                    "Worker requires " + topicPrefix + "* topic and " + groupPrefix + "* group");
        }
    }
}
