package com.zerored.gmie.integration;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;

/** Bounded reader of the published MBDC v1 topic contract, qualified on an isolated broker. */
public final class MbdcBrokerInput implements AutoCloseable {
    private static final Duration IO = Duration.ofSeconds(4);
    private static final int MAX_BYTES = 65_536;
    public enum Status { IDLE, STORED, UNQUALIFIED, SCOPE_CHANGED, UNAVAILABLE }

    @FunctionalInterface
    public interface Decoder {
        Optional<Observation> decode(byte[] wire, MbdcInput.Delivery delivery, Instant received);
    }

    private final OperationalEvidenceJournal journal;
    private final OperationalEvidenceJournal.Stream stream;
    private final OperationalEvidenceJournal.BrokerPin pin;
    private final TopicPartition partition;
    private final Decoder decoder;
    private final Clock clock;
    private final Admin admin;
    private final KafkaConsumer<String, byte[]> consumer;

    private MbdcBrokerInput(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                           OperationalEvidenceJournal.BrokerPin pin, Properties config, Decoder decoder, Clock clock) {
        this.journal = Objects.requireNonNull(journal);
        this.stream = Objects.requireNonNull(stream);
        this.pin = Objects.requireNonNull(pin);
        this.partition = new TopicPartition(pin.topic(), pin.partition());
        this.decoder = Objects.requireNonNull(decoder);
        this.clock = Objects.requireNonNull(clock);
        var reader = new KafkaConsumer<>(config, new StringDeserializer(), new ByteArrayDeserializer());
        try {
            this.admin = Admin.create(config);
        } catch (RuntimeException unavailable) {
            reader.close(org.apache.kafka.clients.consumer.CloseOptions.timeout(Duration.ZERO));
            throw unavailable;
        }
        this.consumer = reader;
    }

    public static MbdcBrokerInput verification(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                                               OperationalEvidenceJournal.BrokerPin pin, String bootstrap, String jaas,
                                               Decoder decoder, Clock clock) {
        if (journal.environment() != OperationalRepository.Environment.VERIFICATION
                || !bootstrap.matches("127\\.0\\.0\\.1:[0-9]{1,5}") || jaas == null || jaas.length() > 4096) {
            throw new IllegalArgumentException("MBDC broker fixture requires an authenticated loopback verification installation");
        }
        var settings = new Properties();
        settings.putAll(Map.ofEntries(Map.entry("bootstrap.servers", bootstrap), Map.entry("security.protocol", "SASL_PLAINTEXT"),
                Map.entry("sasl.mechanism", "PLAIN"), Map.entry("sasl.jaas.config", jaas),
                Map.entry("enable.auto.commit", "false"), Map.entry("auto.offset.reset", "none"),
                Map.entry("isolation.level", "read_committed"), Map.entry("max.poll.records", "16"),
                Map.entry("fetch.max.bytes", Integer.toString(MAX_BYTES * 16)),
                Map.entry("max.partition.fetch.bytes", Integer.toString(MAX_BYTES)),
                Map.entry("request.timeout.ms", "3500"), Map.entry("default.api.timeout.ms", "4000"),
                Map.entry("allow.auto.create.topics", "false")));
        return new MbdcBrokerInput(journal, stream, pin, settings, decoder, clock);
    }

    /** Database position controls each bounded poll. A Kafka group commit alone cannot advance evidence. */
    public Status poll(Duration wait) {
        if (wait.isNegative() || wait.compareTo(IO) > 0) throw new IllegalArgumentException("Invalid MBDC polling bound");
        try {
            var position = journal.nextPosition(stream, pin);
            if (position.isEmpty()) return Status.UNQUALIFIED;
            if (!pinnedTopic()) return Status.SCOPE_CHANGED;
            journal.witness(stream);
            if (!consumer.assignment().contains(partition)) consumer.assign(java.util.List.of(partition));
            consumer.seek(partition, position.orElseThrow());
            Status state = Status.IDLE;
            for (var record : consumer.poll(wait).records(partition)) {
                var received = clock.instant();
                if (!pinnedTopic()) return Status.SCOPE_CHANGED;
                if (record.value() == null || record.value().length > MAX_BYTES || !canonicalKey(record)) return Status.UNQUALIFIED;
                var delivery = new MbdcInput.Delivery(MbdcInput.DeliveryLane.ACCEPTED_STREAM_FIXTURE, "KITE",
                        record.topic(), record.key(), record.partition(), record.offset());
                var qualified = decoder.decode(record.value(), delivery, received);
                if (qualified.isEmpty()) return Status.UNQUALIFIED;
                var result = journal.appendBroker(stream, qualified.orElseThrow(), pin, record.offset());
                if (result != OperationalRepository.Admission.STORED && result != OperationalRepository.Admission.DUPLICATE) {
                    return Status.UNQUALIFIED;
                }
                journal.witness(stream);
                state = Status.STORED;
            }
            return state;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Status.UNAVAILABLE;
        } catch (org.apache.kafka.common.KafkaException | java.util.concurrent.ExecutionException |
                 java.util.concurrent.TimeoutException | OperationalRepository.Unavailable unavailable) {
            return Status.UNAVAILABLE;
        }
    }

    private boolean pinnedTopic() throws InterruptedException, java.util.concurrent.ExecutionException, java.util.concurrent.TimeoutException {
        var actualCluster = admin.describeCluster().clusterId().get(IO.toMillis(), TimeUnit.MILLISECONDS);
        if (!pin.cluster().equals(actualCluster)) return false;
        var description = admin.describeTopics(java.util.List.of(pin.topic())).allTopicNames()
                .get(IO.toMillis(), TimeUnit.MILLISECONDS).get(pin.topic());
        return pin.topicId().equals(description.topicId().toString()) && description.partitions().size() > pin.partition();
    }

    private static boolean canonicalKey(ConsumerRecord<String, byte[]> record) {
        if (record.key() == null || record.key().length() != 36) return false;
        try {
            return UUID.fromString(record.key()).toString().equals(record.key());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    @Override public void close() {
        try {
            consumer.close(org.apache.kafka.clients.consumer.CloseOptions.timeout(IO));
        } finally {
            admin.close(IO);
        }
    }
}
