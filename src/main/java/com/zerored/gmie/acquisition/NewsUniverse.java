package com.zerored.gmie.acquisition;

import static com.zerored.gmie.evidence.ObservationIdentity.versionedSourceKey;

import com.zerored.gmie.acquisition.ProviderRequest.NewsInstrument;
import com.zerored.gmie.constituent.ConstituentAuthority;
import com.zerored.gmie.constituent.ConstituentAuthority.CompanyId;
import com.zerored.gmie.constituent.ConstituentPlan;
import com.zerored.gmie.constituent.ConstituentPlanner;
import com.zerored.gmie.constituent.ConstituentPlanner.NseRoster;
import com.zerored.gmie.temporal.TemporalEvidence;
import com.zerored.gmie.temporal.TemporalEvidence.Cut;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Verified, effective NIFTY 50 scope for one offline monitoring cycle. A request does not establish issuer relevance. */
public final class NewsUniverse {
    private final ConstituentPlanner planner;
    private final Cut cut;
    private final NseRoster roster;
    private final List<NewsInstrument> instruments;
    private final String edition;

    private NewsUniverse(ConstituentPlanner planner, Cut cut, NseRoster roster) {
        this.planner = planner;
        this.cut = cut;
        this.roster = roster;
        instruments = roster.members().stream().map(m ->
                new NewsInstrument(m.row().company(), m.security().isin().orElseThrow())).toList();
        var coordinates = new ArrayList<String>();
        coordinates.add(roster.policy());
        coordinates.add(roster.membership().definition().reference());
        coordinates.add(membership().publication().claim().revision().revisionId().key());
        for (var member : roster.members()) {
            var row = member.row();
            coordinates.add(versionedSourceKey("news-member-v1", row.company().value(), member.security().id(),
                    member.security().isin().orElseThrow(), member.listing().id(), row.effective().from().toString(),
                    row.effective().until().toString(), member.issuer().definition().reference(),
                    member.issuer().proof().publication().claim().revision().revisionId().key()));
        }
        edition = versionedSourceKey("news-roster-v1", coordinates.toArray(String[]::new));
    }

    public static Optional<NewsUniverse> plan(ConstituentPlanner planner, Cut cut) {
        return planner.nseRoster(cut).map(verified -> new NewsUniverse(planner, cut, verified));
    }

    public String edition() { return edition; }
    public String version() { return roster.membership().definition().version(); }
    public ConstituentPlan.Proof membership() { return roster.membership().proof(); }
    public Cut cut() { return cut; }
    public List<NewsInstrument> instruments() { return instruments; }
    public List<String> keys() { return instruments.stream().map(NewsInstrument::key).toList(); }

    public Optional<CompanyId> company(String key) {
        return instruments.stream().filter(i -> i.key().equals(key)).map(NewsInstrument::company).findFirst();
    }

    /** Rebuild the entire authorized roster, including publication, grant and listing witnesses, at each guard. */
    public boolean current(Instant now) {
        if (now.isBefore(cut.decisionAt())) return false;
        var current = new Cut(now, now, cut.mode(), TemporalEvidence.Use.KNOWN_CONTEXT, Optional.empty());
        return planner.nseRoster(current).filter(roster::equals).isPresent();
    }

    /** One validation for page formation. Each request independently checks the same roster at dispatch and acceptance. */
    public Optional<List<ProviderRequest>> page(int keysPerRequest, int pageNumber, int pageSize, Instant now) {
        if (keysPerRequest < 1 || keysPerRequest > 30 || pageNumber < 1 || pageNumber > 100 || pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("Invalid bounded news page");
        }
        if (!current(now)) return Optional.empty();
        var requests = new ArrayList<ProviderRequest>();
        for (int start = 0; start < instruments.size(); start += keysPerRequest) {
            var batch = instruments.subList(start, Math.min(start + keysPerRequest, instruments.size()));
            requests.add(ProviderRequest.pinnedNews(this, batch, pageNumber, pageSize));
        }
        return Optional.of(List.copyOf(requests));
    }

    /** Evaluate publication, decision or an explicitly supplied session instant independently of acquisition membership. */
    public Optional<ConstituentPlan.Result> interpret(String key, Instant eventAt, Cut decision) {
        var target = instruments.stream().filter(i -> i.key().equals(key)).findFirst().orElse(null);
        if (target == null || eventAt.isAfter(decision.decisionAt())) return Optional.empty();
        var mention = new ConstituentPlan.Mention(new ConstituentPlan.Isin(target.isin()),
                ConstituentPlan.MentionRole.DIRECT_SUBJECT, Optional.empty());
        var result = planner.plan(new ConstituentPlan.Request(ConstituentAuthority.INDEX, decision,
                new ConstituentPlan.EventSpan(eventAt, eventAt), List.of(mention)));
        var identity = result.decisions().getFirst().identity();
        if (identity.company().filter(c -> c.definition().company().equals(target.company())).isEmpty()) return Optional.empty();
        return Optional.of(result);
    }
}
