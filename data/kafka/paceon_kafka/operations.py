"""Read-only lag diagnostics and bounded-field librdkafka statistics logging."""

import json


def report_statistics(payload, reporter):
    try:
        stats = json.loads(payload)
        for topic, value in stats.get("topics", {}).items():
            for partition, metrics in value.get("partitions", {}).items():
                lag = metrics.get("consumer_lag")
                if int(partition) >= 0 and type(lag) is int and lag >= 0:
                    reporter.emit("consumer_position_lag", topic=topic, partition=int(partition), offsets=lag)
    except (ValueError, TypeError, AttributeError):
        reporter.emit("statistics_unavailable")


def lag_rows(consumer, partitions):
    """High watermark minus broker-committed next offset; unset/out-of-range stays unknown."""
    committed = consumer.committed(partitions, timeout=5)
    result = []
    for part in committed:
        if part.error:
            raise RuntimeError("Cannot read committed offset")
        low, high = consumer.get_watermark_offsets(part, timeout=5, cached=False)
        offset = part.offset
        state = "known" if low <= offset <= high else ("uncommitted" if offset < 0 else "out_of_range")
        result.append({"topic": part.topic, "partition": part.partition, "low": low, "high": high,
                       "committed_next_offset": offset if offset >= 0 else None,
                       "lag_offsets": high - offset if state == "known" else None, "state": state})
    return result


def inspect_lag(bootstrap, topic, group):
    from confluent_kafka import Consumer, TopicPartition
    consumer = Consumer({"bootstrap.servers": bootstrap, "group.id": group, "enable.auto.commit": False,
                         "enable.auto.offset.store": False, "allow.auto.create.topics": False})
    try:
        metadata = consumer.list_topics(topic=topic, timeout=5).topics.get(topic)
        if metadata is None or metadata.error:
            raise RuntimeError("Topic metadata unavailable")
        rows = lag_rows(consumer, [TopicPartition(topic, p) for p in sorted(metadata.partitions)])
        return {"group": group, "partitions": rows, "atomic_snapshot": False,
                "total_lag_offsets": sum(r["lag_offsets"] for r in rows) if all(r["state"] == "known" for r in rows) else None}
    finally:
        consumer.close()
