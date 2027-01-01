package com.zerored.gmie.integration;

import com.zerored.gmie.evidence.Observation;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.storage.OperationalEvidenceJournal;
import com.zerored.gmie.storage.OperationalRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;

/** Bounded reader of the published MBDC v1 topic contract, qualified on an isolated broker. */
public final class MbdcBrokerInput implements AutoCloseable {
    /** Optional local profiling. Only fixed stage names and counts, never identifiers or wire data. */
    @jdk.jfr.Name("gmie.ReaderStep")
    @jdk.jfr.Enabled(false)
    @jdk.jfr.StackTrace(false)
    static final class ReaderStep extends jdk.jfr.Event implements AutoCloseable {
        String operation;
        int count;
        ReaderStep(String operation) {
            this.operation = operation;
            begin();
        }
        @Override public void close() { commit(); }
    }

    private static final Duration IO = Duration.ofSeconds(4);
    private static final int MAX_BYTES = 65_536;
    public enum Status { IDLE, STORED, EXCLUDED, UNQUALIFIED, CONTRADICTORY, UNAUTHORIZED, MISSING_PREDECESSOR,
        GAP, RETENTION_LOST, SCOPE_CHANGED, UNAVAILABLE, ORDER_UNPROVEN, FENCED, CANCELLED }

    /** A bounded poll may leave a fetched suffix. The next seek always uses the durable cursor. */
    public record Control(int batch, Duration work, UUID permission, Set<UUID> scopes, List<String> bindings, List<String> exclusions) {
        public boolean approved(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                                OperationalEvidenceJournal.BrokerPin pin) {
            return journal.approved(stream,pin,permission,scopes,bindings,exclusions);
        }
        public Control {
            bindings=List.copyOf(bindings);
            exclusions=List.copyOf(exclusions);
            scopes=Set.copyOf(scopes);
            Objects.requireNonNull(permission);
            if (batch<1 || batch>16 || work.toMillis()<1 || work.toSeconds()>120 || scopes.isEmpty() || scopes.size()>128)
                throw new IllegalArgumentException("Invalid reader limits");
        }
    }

    public record Progress(long next, long highWater, int stored, int duplicates, int excluded, int witnessed,
                           String stage) { }
    public record Diagnostic(String stage,Instant receipt,int historyRows,int withheldRows,
                             OperationalEvidenceJournal.AdmissionTiming timing) { }
    private Instant receipt;
    private int historyRows,withheldRows;

    public Diagnostic diagnostic() {
        return new Diagnostic(stage,receipt,historyRows,withheldRows,admitting ? journal.timing() : null);
    }

    private boolean admitting;
    private volatile boolean stopping;
    private long nextOffset=-1, highWater=-1, continuation=-1;
    private int stored,duplicates,excluded,witnessed;
    private String stage="START";

    public Progress progress() {
        return new Progress(nextOffset,highWater,stored,duplicates,excluded,witnessed,stage);
    }

    /** Only wakeup may cross the consumer thread boundary. */
    public void cancel() {
        stopping=true;
        consumer.wakeup();
    }

    @FunctionalInterface
    public interface Decoder {
        Optional<Observation> decode(byte[] wire, MbdcInput.Delivery delivery, Instant received);
    }

    // Production binds the decoder to this journal, stream and transport. A client-supplied
    // Optional<Observation> cannot attest a production record or recover its predecessor.
    private record BoundDecoder(List<MbdcInput.BrokerBinding> bindings, GlobalMarketOfflineMapper mapper,
                                OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream, Clock clock) implements Decoder {
        MbdcInput.Market market(byte[] wire, MbdcInput.Delivery delivery, Instant received, MbdcInput.BrokerBinding binding,
                                java.util.function.Consumer<List<OperationalEvidenceJournal.Entry>> inspect) {
            var arrival = new MbdcInput.Arrival("mbdc-broker-receipt",received,received,received,received,
                    TemporalEvidence.Origin.CONTEMPORANEOUS);
            var cut = new TemporalEvidence.Cut(received,received,TemporalEvidence.Mode.LIVE,
                    TemporalEvidence.Use.KNOWN_CONTEXT,Optional.empty());
            return MbdcInput.acceptedBroker(wire,delivery,binding,arrival,mapper,Optional.empty(),
                    Optional.of(new MbdcInput.History(clock,subject -> {
                        try (var ignored = new ReaderStep("history")) {
                            var entries=journal.history(stream,subject,cut);
                            inspect.accept(entries);
                            return entries;
                        }
                    })));
        }

        @Override public Optional<Observation> decode(byte[] wire, MbdcInput.Delivery delivery, Instant received) {
            throw new IllegalStateException("Authenticated decoding requires an authorized binding");
        }
    }

    private final OperationalEvidenceJournal journal;
    private final OperationalEvidenceJournal.Stream stream;
    private final OperationalEvidenceJournal.BrokerPin pin;
    private final TopicPartition partition;
    private final Decoder decoder;
    private final Clock clock;
    private final Set<String> brokerAddresses;
    private final String sourceProvider;
    private final boolean live;
    private final Admin admin;
    private final KafkaConsumer<String, byte[]> consumer;

    private MbdcBrokerInput(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                           OperationalEvidenceJournal.BrokerPin pin, Properties config, Decoder decoder, Clock clock,
                           Set<String> brokerAddresses, String sourceProvider, boolean live) {
        this.journal = Objects.requireNonNull(journal);
        this.stream = Objects.requireNonNull(stream);
        this.pin = Objects.requireNonNull(pin);
        this.partition = new TopicPartition(pin.topic(), pin.partition());
        this.decoder = Objects.requireNonNull(decoder);
        this.clock = Objects.requireNonNull(clock);
        this.brokerAddresses = Set.copyOf(brokerAddresses);
        this.sourceProvider = Objects.requireNonNull(sourceProvider);
        this.live = live;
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
        var settings = boundedSettings(bootstrap);
        settings.setProperty("security.protocol", "SASL_PLAINTEXT");
        settings.setProperty("sasl.mechanism", "PLAIN");
        settings.setProperty("sasl.jaas.config", jaas);
        return new MbdcBrokerInput(journal, stream, pin, settings, decoder, clock, Set.of(bootstrap), "KITE", false);
    }

    public enum Authentication { PLAIN, SCRAM_SHA_512 }

    public record TlsPolicy(List<String> bootstrap, Set<String> advertised, Path trustPem, String sourceProvider,
                            Authentication authentication) {
        public TlsPolicy {
            bootstrap = List.copyOf(bootstrap);
            advertised = Set.copyOf(advertised);
            if (bootstrap.isEmpty() || bootstrap.size()>8 || advertised.isEmpty() || advertised.size()>16
                    || !advertised.containsAll(bootstrap) || advertised.stream().anyMatch(address -> !allowedAddress(address))
                    || trustPem == null || !trustPem.isAbsolute() || !trustPem.normalize().equals(trustPem)
                    || !Files.isRegularFile(trustPem, LinkOption.NOFOLLOW_LINKS)
                    || sourceProvider == null || !sourceProvider.matches("[A-Z][A-Z0-9_-]{0,31}") || authentication == null) {
                throw new IllegalArgumentException("Invalid MBDC authenticated broker references");
            }
        }
    }

    public static MbdcBrokerInput authenticated(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                                                OperationalEvidenceJournal.BrokerPin pin, TlsPolicy policy,
                                                String principal, String credential, MbdcInput.BrokerBinding binding,
                                                GlobalMarketOfflineMapper mapper, Clock clock) {
        return authenticated(journal,stream,pin,policy,principal,credential,List.of(binding),mapper,clock);
    }

    public static MbdcBrokerInput authenticated(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                                                OperationalEvidenceJournal.BrokerPin pin, TlsPolicy policy,
                                                String principal, String credential, List<MbdcInput.BrokerBinding> bindings,
                                                GlobalMarketOfflineMapper mapper, Clock clock) {
        if (bindings.isEmpty() || bindings.size()>64) throw new IllegalArgumentException("Invalid binding count");
        var plan = List.copyOf(bindings);
        if (journal.environment() != OperationalRepository.Environment.PRODUCTION
                || stream.namespace()!=Namespace.LIVE || !journal.ownsPin(pin)
                || plan.stream().anyMatch(b -> !b.provider().equals(policy.sourceProvider()) || !b.dataset().equals(stream.dataset().id())
                    || !b.sourceInstance().equals(plan.getFirst().sourceInstance()))) {
            throw new IllegalArgumentException("Incompatible authenticated market stream");
        }
        return authenticated(journal,stream,pin,policy,principal,credential,
                new BoundDecoder(plan,Objects.requireNonNull(mapper),journal,stream,clock),clock);
    }

    /** The same TLS transport is used by the isolated broker and by explicitly provisioned live installations. */
    public static MbdcBrokerInput authenticated(OperationalEvidenceJournal journal, OperationalEvidenceJournal.Stream stream,
                                                OperationalEvidenceJournal.BrokerPin pin, TlsPolicy policy,
                                                String principal, String credential, Decoder decoder, Clock clock) {
        if (journal.environment() == OperationalRepository.Environment.PRODUCTION && !(decoder instanceof BoundDecoder)) {
            throw new IllegalArgumentException("Production requires a bound MBDC decoder");
        }
        if (principal == null || !principal.matches("[A-Za-z0-9_-]{1,80}") || credential == null
                || !credential.matches("[A-Za-z0-9_-]{20,160}") || journal.nextPosition(stream,pin).isEmpty()) {
            throw new IllegalArgumentException("No eligible MBDC subscription or restricted credential");
        }
        var settings = boundedSettings(String.join(",", policy.bootstrap()));
        var mechanism = policy.authentication() == Authentication.PLAIN ? "PLAIN" : "SCRAM-SHA-512";
        var module = policy.authentication() == Authentication.PLAIN ? "org.apache.kafka.common.security.plain.PlainLoginModule"
                : "org.apache.kafka.common.security.scram.ScramLoginModule";
        settings.setProperty("security.protocol", "SASL_SSL");
        settings.setProperty("ssl.endpoint.identification.algorithm", "https");
        settings.setProperty("ssl.truststore.location", policy.trustPem().toString());
        settings.setProperty("ssl.truststore.type", "PEM");
        settings.setProperty("sasl.mechanism", mechanism);
        settings.setProperty("sasl.jaas.config", module + " required username=\"" + principal + "\" password=\"" + credential + "\";");
        return new MbdcBrokerInput(journal, stream, pin, settings, decoder, clock, policy.advertised(), policy.sourceProvider(),
                journal.environment() == OperationalRepository.Environment.PRODUCTION);
    }

    private static boolean allowedAddress(String address) {
        if (!address.matches("[A-Za-z0-9][A-Za-z0-9.-]{0,252}:[0-9]{1,5}")) return false;
        var port = Integer.parseInt(address.substring(address.lastIndexOf(':') + 1));
        return port > 0 && port <= 65535;
    }

    private static Properties boundedSettings(String bootstrap) {
        var settings = new Properties();
        settings.putAll(Map.ofEntries(Map.entry("bootstrap.servers", bootstrap),
                Map.entry("enable.auto.commit", "false"), Map.entry("auto.offset.reset", "none"),
                Map.entry("isolation.level", "read_committed"), Map.entry("max.poll.records", "16"),
                Map.entry("fetch.max.bytes", Integer.toString(MAX_BYTES * 16)),
                Map.entry("max.partition.fetch.bytes", Integer.toString(MAX_BYTES)),
                Map.entry("request.timeout.ms", "3500"), Map.entry("default.api.timeout.ms", "4000"),
                Map.entry("allow.auto.create.topics", "false")));
        return settings;
    }

    /** Database position controls each bounded poll. A Kafka group commit alone cannot advance evidence. */
    public Status poll(Duration wait) { return poll(wait,null); }

    public Status poll(Duration wait, Control control) {
        if (wait.isNegative() || wait.compareTo(IO) > 0) throw new IllegalArgumentException("Invalid MBDC polling bound");
        stored=duplicates=excluded=witnessed=0;
        stage="POSITION";
        receipt=null;
        historyRows=withheldRows=0;
        admitting=false;
        if (stopping) return Status.CANCELLED;
        // An error, partial poll or reassignment must leave no permission to reuse buffered data.
        long buffered=continuation;
        continuation=-1;
        try {
            var position = control==null ? journal.readerPosition(stream,pin)
                    : journal.approvedPosition(stream,pin,control.permission(),control.scopes(),control.bindings(),control.exclusions());
            if (position.isEmpty()) return Status.UNAUTHORIZED;
            stage="METADATA";
            if (!pinnedTopic()) return Status.SCOPE_CHANGED;
            if (!consumer.assignment().contains(partition)) {
                buffered=-1;
                try (var ignored = new ReaderStep("assign")) { consumer.assign(List.of(partition)); }
            }
            long next = position.orElseThrow().next();
            nextOffset=next;
            try (var ignored = new ReaderStep("bounds")) {
                if (consumer.beginningOffsets(List.of(partition),IO).get(partition)>next)
                    return pinnedTopic() ? Status.RETENTION_LOST : Status.SCOPE_CHANGED;
                highWater=consumer.endOffsets(List.of(partition),IO).get(partition);
            }
            if (!position.get().completePrefix() || highWater<next)
                return pinnedTopic() ? Status.GAP : Status.SCOPE_CHANGED;
            if (stopping) return Status.CANCELLED;
            stage="WITNESS";
            witnessed=journal.witness(stream);
            stage="POLL";
            if (next!=buffered || consumer.position(partition,IO)!=next) {
                try (var ignored = new ReaderStep("seek")) { consumer.seek(partition, next); }
            }
            List<ConsumerRecord<String,byte[]>> records;
            try (var step = new ReaderStep("poll")) {
                records=consumer.poll(wait).records(partition);
                step.count = records.size();
            } catch (org.apache.kafka.clients.consumer.OffsetOutOfRangeException changed) {
                // A replacement topic can shrink to offset zero between metadata and fetch.
                if (!pinnedTopic()) return Status.SCOPE_CHANGED;
                return consumer.beginningOffsets(List.of(partition),IO).get(partition)>next
                        ? Status.RETENTION_LOST : Status.GAP;
            }
            // Tick packets have no predecessor reads. Confirm their already committed
            // prefix together, even if the next record blocks. A crash leaves V18 work.
            boolean groupTicks=live && control!=null && pin.topic().equals("marketdata.ticks.normalized");
            Status state=consume(records,next,control,groupTicks);
            if (groupTicks && stored+duplicates>0 && !stopping && state!=Status.FENCED) {
                String prior=stage;
                stage="WITNESS";
                witnessed+=journal.witness(stream);
                stage=prior;
            }
            if (state!=Status.IDLE && state!=Status.STORED && state!=Status.EXCLUDED) return state;
            if (stored+duplicates+excluded<records.size()) return state;
            stage="POSITION";
            long actual;
            try (var ignored = new ReaderStep("position")) {
                actual=consumer.position(partition,IO);
            }
            if (actual>nextOffset) return pinnedTopic() ? Status.GAP : Status.SCOPE_CHANGED;
            if (control!=null && !pinnedTopic()) return Status.SCOPE_CHANGED;
            if (actual==nextOffset) continuation=nextOffset;
            stage="COMPLETE";
            return state;
        } catch (OperationalEvidenceJournal.Fenced lost) {
            return Status.FENCED;
        } catch (org.apache.kafka.common.errors.WakeupException cancelled) {
            return stopping ? Status.CANCELLED : Status.UNAVAILABLE;
        } catch (org.apache.kafka.common.errors.AuthenticationException | org.apache.kafka.common.errors.AuthorizationException denied) {
            return Status.UNAUTHORIZED;
        } catch (org.apache.kafka.clients.consumer.OffsetOutOfRangeException lost) {
            return Status.RETENTION_LOST;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Status.UNAVAILABLE;
        } catch (java.util.concurrent.ExecutionException failed) {
            if (failed.getCause() instanceof org.apache.kafka.common.errors.UnknownTopicOrPartitionException)
                stage="TOPIC_UNAVAILABLE";
            return metadataFailure(failed.getCause());
        } catch (org.apache.kafka.common.errors.BrokerNotAvailableException unavailable) {
            stage="BROKER_UNAVAILABLE";
            return Status.UNAVAILABLE;
        } catch (OperationalRepository.Unavailable failure) {
            return failure.denied() ? Status.UNAUTHORIZED : Status.UNAVAILABLE;
        } catch (org.apache.kafka.common.KafkaException | java.util.concurrent.TimeoutException unavailable) {
            return Status.UNAVAILABLE;
        }
    }

    private Status consume(List<ConsumerRecord<String,byte[]>> records,long next,Control control,boolean groupTicks)
            throws InterruptedException, java.util.concurrent.ExecutionException, java.util.concurrent.TimeoutException {
        Status state=Status.IDLE;
        long started=System.nanoTime();
        for (var record : records) {
            if (stopping) return Status.CANCELLED;
            if (control!=null && state!=Status.IDLE && (stored+duplicates+excluded>=control.batch()
                    || System.nanoTime()-started>=control.work().toNanos())) return state;
            stage="RECORD";
            if (record.offset()!=next) return pinnedTopic() ? Status.GAP : Status.SCOPE_CHANGED;
            var received = clock.instant();
            receipt=received;
            historyRows=withheldRows=0;
            admitting=false;
            if (!pinnedTopic()) return Status.SCOPE_CHANGED;
            if (record.value() == null || record.value().length > MAX_BYTES || !canonicalKey(record)) return Status.UNQUALIFIED;
            var delivery = new MbdcInput.Delivery(live ? MbdcInput.DeliveryLane.AUTHENTICATED_BROKER
                    : MbdcInput.DeliveryLane.ACCEPTED_STREAM_FIXTURE, sourceProvider,
                    record.topic(), record.key(), record.partition(), record.offset());
            if (live && !compatibleHeaders(record)) return Status.UNQUALIFIED;
            try (var ignored = new ReaderStep("record")) {
                state = process(record.value(),delivery,received,control);
            }
            if (state!=Status.STORED && state!=Status.EXCLUDED) return state;
            nextOffset=++next;
            if (state==Status.EXCLUDED) excluded++;
            else if (!groupTicks) {
                stage="WITNESS";
                witnessed+=journal.witness(stream);
            }
        }
        return state;
    }

    private Status process(byte[] wire, MbdcInput.Delivery delivery, Instant received, Control control)
            throws InterruptedException, java.util.concurrent.ExecutionException, java.util.concurrent.TimeoutException {
        if (!live) {
            var fact = decoder.decode(wire,delivery,received);
            if (fact.isPresent()) return result(journal.appendBroker(stream,fact.get(),pin,delivery.offset()));
        }
        stage="IDENTITY";
        var parsed = MbdcInput.exclusionKey(wire,delivery,received);
        if (parsed.isEmpty()) return Status.UNQUALIFIED;
        var key = parsed.get();
        var bound = live ? (BoundDecoder)decoder : null;
        if (live && !bound.bindings().getFirst().sourceInstance().equals(key.instance())) return Status.UNQUALIFIED;
        var matches = live ? bound.bindings().stream().filter(b -> b.covers(key)).toList() : List.<MbdcInput.BrokerBinding>of();
        if (matches.size()>1) return Status.CONTRADICTORY;
        var reference = matches.isEmpty() ? "" : matches.getFirst().reference();
        var exclusion = live ? key.exclusion() : "";
        var identity = new OperationalEvidenceJournal.BrokerMarketIdentity(sourceProvider,key.instrument(),key.token(),received,reference);
        stage="AUTHORITY";
        var decision = journal.brokerDecision(stream,pin,identity,key.start(),key.observed(),exclusion);
        var scope = decision.scope();
        if (scope==OperationalEvidenceJournal.BrokerScope.CONTRADICTORY) return Status.CONTRADICTORY;
        if (scope==OperationalEvidenceJournal.BrokerScope.UNKNOWN) return live ? Status.UNAUTHORIZED : Status.UNQUALIFIED;
        if (control!=null && (!control.permission().equals(decision.permissionEdition())
                || !control.scopes().contains(decision.scopeEdition()))) return Status.UNAUTHORIZED;
        identity = identity.pinned(decision);
        if (scope==OperationalEvidenceJournal.BrokerScope.EXCLUDED) {
            if (control!=null && !pinnedTopic()) return Status.SCOPE_CHANGED;
            if (stopping) return Status.CANCELLED;
            return journal.excludeBroker(stream,pin,delivery.offset(),identity,key.start(),key.observed(),exclusion)
                    ? Status.EXCLUDED : Status.UNAUTHORIZED;
        }
        if (matches.isEmpty()) return Status.UNQUALIFIED;
        stage="DECODE";
        MbdcInput.Market market;
        try (var ignored = new ReaderStep("decode")) {
            market = bound.market(wire,delivery,received,matches.getFirst(),entries -> {
                historyRows=entries.size();
                withheldRows=(int)entries.stream().filter(row -> row.observation().isEmpty()).count();
            });
        }
        stage="DECODE_"+market.state().name();
        if (market.state()==MbdcInput.State.MISSING_PREDECESSOR) return Status.MISSING_PREDECESSOR;
        if (market.state()!=MbdcInput.State.QUALIFIED) return Status.UNQUALIFIED;
        if (control!=null && !pinnedTopic()) return Status.SCOPE_CHANGED;
        if (stopping) return Status.CANCELLED;
        stage="ADMISSION";
        admitting=true;
        return result(journal.appendAuthenticatedBroker(stream,market.fact().orElseThrow(),pin,delivery.offset(),identity));
    }

    private Status result(OperationalRepository.Admission admission) {
        stage=admission.name();
        if (admission==OperationalRepository.Admission.STORED) stored++;
        if (admission==OperationalRepository.Admission.DUPLICATE) duplicates++;
        return switch (admission) {
            case STORED, DUPLICATE -> Status.STORED;
            case CONFLICT -> Status.CONTRADICTORY;
            case ORDER_UNPROVEN -> Status.ORDER_UNPROVEN;
            case DENIED -> Status.UNAUTHORIZED;
            default -> Status.UNQUALIFIED;
        };
    }

    private boolean pinnedTopic() throws InterruptedException, java.util.concurrent.ExecutionException, java.util.concurrent.TimeoutException {
        try (var ignored = new ReaderStep("metadata")) {
            return checkTopic();
        }
    }

    // A retiring broker can return incomplete metadata. Deny this poll, then
    // require the entire original pin and retained range on a bounded retry.
    static Status metadataFailure(Throwable cause) {
        if (cause instanceof org.apache.kafka.common.errors.AuthenticationException
                || cause instanceof org.apache.kafka.common.errors.AuthorizationException) return Status.UNAUTHORIZED;
        return Status.UNAVAILABLE;
    }

    static boolean pinnedNodes(Collection<Node> nodes, Set<String> addresses) {
        if (nodes.isEmpty())
            throw new org.apache.kafka.common.errors.BrokerNotAvailableException("No broker available to verify scope");
        return nodes.stream().allMatch(node -> addresses.contains(node.host() + ":" + node.port()));
    }

    private boolean checkTopic() throws InterruptedException, java.util.concurrent.ExecutionException, java.util.concurrent.TimeoutException {
        var cluster = admin.describeCluster();
        var actualCluster = cluster.clusterId().get(IO.toMillis(), TimeUnit.MILLISECONDS);
        if (!pin.cluster().equals(actualCluster)) return false;
        var nodes = cluster.nodes().get(IO.toMillis(), TimeUnit.MILLISECONDS);
        if (!pinnedNodes(nodes,brokerAddresses)) return false;
        var description = admin.describeTopics(java.util.List.of(pin.topic())).allTopicNames()
                .get(IO.toMillis(), TimeUnit.MILLISECONDS).get(pin.topic());
        return !org.apache.kafka.common.Uuid.ZERO_UUID.equals(description.topicId())
                && pin.topicId().equals(description.topicId().toString()) && description.partitions().size() > pin.partition();
    }

    static boolean compatibleHeaders(ConsumerRecord<String,byte[]> record) {
        var scopes = record.headers().headers("mbdc-candle-scope").iterator();
        if ("marketdata.ticks.normalized".equals(record.topic())) return !scopes.hasNext();
        // The publisher explicitly does not attest scope. Require its single known marker
        // AND independent current database scope, even for metadata-only exclusions.
        return scopes.hasNext() && java.util.Arrays.equals(scopes.next().value(),
                "UNVERIFIED_V1".getBytes(java.nio.charset.StandardCharsets.US_ASCII)) && !scopes.hasNext();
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
