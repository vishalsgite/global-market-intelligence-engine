package com.zerored.gmie.acquisition;

import com.zerored.gmie.context.ContextModel.MarketOrigin;
import com.zerored.gmie.context.DomesticAuthority.Underlying;
import com.zerored.gmie.evidence.Observation.Unit;
import com.zerored.gmie.evidence.ObservationIdentity.Namespace;
import com.zerored.gmie.integration.MbdcBrokerInput;
import com.zerored.gmie.integration.MbdcInput;
import com.zerored.gmie.source.SourceCatalog;
import com.zerored.gmie.source.global.GlobalMarketOfflineMapper;
import com.zerored.gmie.source.global.GlobalSession;
import com.zerored.gmie.storage.OperationalEvidenceJournal.BrokerPin;
import com.zerored.gmie.storage.OperationalEvidenceJournal.Stream;
import com.zerored.gmie.temporal.TemporalEvidence.Window;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** One worker, one partition and at most one fetched batch per explicit assignment. */
@ConfigurationProperties(prefix="gmie-operational.mbdc",ignoreUnknownFields=false)
public record MbdcReaderSettings(UUID instance, MbdcBrokerInput.TlsPolicy tls, String principal, String credentialEdition,
        boolean immutableTopics, List<Assignment> assignments, @DefaultValue("2") int maxReaders,
        @DefaultValue("8") int batch, @DefaultValue("500ms") Duration poll, @DefaultValue("3s") Duration work,
        @DefaultValue("30s") Duration lease, @DefaultValue("8s") Duration renew, @DefaultValue("15s") Duration healthAge,
        @DefaultValue("20s") Duration startup, @DefaultValue("25s") Duration shutdown,
        @DefaultValue("8") int retries, @DefaultValue("250ms") Duration backoff, @DefaultValue("5s") Duration maxBackoff,
        @DefaultValue("90s") Duration budget) {

    public MbdcReaderSettings {
        Objects.requireNonNull(instance);
        assignments=List.copyOf(assignments);
        if (!immutableTopics || tls==null || !"KITE".equals(tls.sourceProvider())
                || principal==null || !principal.matches("[A-Za-z0-9_-]{1,80}")
                || credentialEdition==null || !credentialEdition.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,79}")
                || assignments.isEmpty() || assignments.size()>maxReaders || maxReaders>16
                || batch<1 || batch>16 || retries<1 || retries>50
                || outside(poll,100,4000) || outside(work,100,30000) || outside(lease,5000,300000)
                || outside(renew,500,120000) || renew.plus(poll).plus(work).compareTo(lease)>=0
                || outside(healthAge,500,300000) || healthAge.compareTo(poll)<=0 || healthAge.compareTo(lease)>0
                || outside(startup,1000,120000) || outside(shutdown,1000,120000)
                || outside(backoff,100,10000) || outside(maxBackoff,backoff.toMillis(),60000)
                || outside(budget,maxBackoff.toMillis(),600000)) {
            throw new IllegalArgumentException("Invalid MBDC activation or scheduling bounds");
        }
        var ids=new HashSet<UUID>();
        var partitions=new HashSet<String>();
        for (var route:assignments) {
            var pin=route.pin();
            if (!ids.add(pin.subscription()) || !partitions.add(pin.cluster()+"/"+pin.topic()+"/"+pin.partition())
                    || !pin.cluster().equals(assignments.getFirst().pin().cluster()))
                throw new IllegalArgumentException("Duplicate or inconsistent MBDC assignment");
        }
    }

    private static boolean outside(Duration value,long min,long max) {
        return value==null || value.toMillis()<min || value.toMillis()>max;
    }

    public record Instrument(UUID canonical,long token,String definition, Underlying underlying, MarketOrigin origin,
                             Instant effectiveFrom,Instant effectiveUntil) { }

    public record Assignment(BrokerPin pin,UUID streamId,String datasetName,String entitlement,UUID permission,
            List<UUID> scopes,String sourceInstance,List<MbdcInput.CaptureEpoch> captures,boolean legacyTicks,
            String sessionId,String venue,String calendar,ZoneId zone,LocalDate date,GlobalSession.Segment segment,
            Instant opens,Instant closes,List<Instrument> instruments) {
        public Assignment {
            Objects.requireNonNull(pin);
            captures=captures==null ? List.of() : List.copyOf(captures);
            scopes=List.copyOf(scopes);
            instruments=List.copyOf(instruments);
            boolean tick=pin.topic().equals("marketdata.ticks.normalized");
            if (instruments.isEmpty() || instruments.size()>64 || scopes.size()>128 || scopes.isEmpty()
                    || Set.copyOf(scopes).size()!=scopes.size() || Set.copyOf(captures).size()!=captures.size()
                    || tick!=sourceInstance.endsWith("/kite/accepted-live-v1")
                    || tick!=(legacyTicks || !captures.isEmpty()))
                throw new IllegalArgumentException("Invalid MBDC assignment");
        }

        Plan compile(int batch,Duration work,String provider) {
            var source=new SourceCatalog.ProviderId(SourceCatalog.Family.MBDC,"MBDC");
            var dataset=new SourceCatalog.Dataset(new SourceCatalog.DatasetId(source,datasetName),SourceCatalog.Route.STREAM,
                    Set.of(SourceCatalog.Capability.STREAM),Set.of(SourceCatalog.Category.MARKET),
                    SourceCatalog.Qualification.CONDITIONAL,GlobalMarketOfflineMapper.SCHEMA,entitlement);
            var session=new GlobalSession(sessionId,venue,calendar,zone,date,segment,Optional.of(new Window(opens,closes)));
            var definitions=new HashMap<String,GlobalMarketOfflineMapper.Instrument>();
            var tokens=new HashSet<Long>();
            var bindings=instruments.stream().map(i -> {
                var definition=new GlobalMarketOfflineMapper.Instrument(i.canonical().toString(),venue,calendar,
                        GlobalMarketOfflineMapper.Basis.CASH_INDEX,Unit.INDEX_POINTS,Optional.empty(),i.definition());
                if (definitions.put(definition.id(),definition)!=null || !tokens.add(i.token()))
                    throw new IllegalArgumentException("Ambiguous MBDC instrument");
                return new MbdcInput.BrokerBinding(i.canonical(),i.token(),MbdcInput.Segment.NSE_EQUITY,session,definition,
                        dataset.id(),new Window(i.effectiveFrom(),i.effectiveUntil()),provider,sourceInstance,
                        i.underlying(),i.origin(),Set.copyOf(captures),legacyTicks);
            }).toList();
            var exclusions=new java.util.ArrayList<String>();
            if (legacyTicks || captures.isEmpty()) exclusions.add(MbdcInput.exclusionReference(sourceInstance));
            for (var capture:captures) exclusions.add(MbdcInput.exclusionReference(sourceInstance,capture));
            return new Plan(pin,new Stream(streamId,dataset,SourceCatalog.Category.MARKET,Namespace.LIVE),bindings,
                    GlobalMarketOfflineMapper.mbdc(dataset,definitions,java.util.Map.of(session.id(),session)),
                    new MbdcBrokerInput.Control(batch,work,permission,Set.copyOf(scopes),
                            bindings.stream().map(MbdcInput.BrokerBinding::reference).toList(),exclusions));
        }
    }

    record Plan(BrokerPin pin,Stream stream,List<MbdcInput.BrokerBinding> bindings,
                GlobalMarketOfflineMapper mapper,MbdcBrokerInput.Control control) { }
}
