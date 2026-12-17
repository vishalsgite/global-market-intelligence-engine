package com.zerored.gmie.news;

import com.zerored.gmie.event.EventModel.Channel;
import com.zerored.gmie.event.EventTaxonomy.Kind;
import com.zerored.gmie.news.NewsEvidence.TextField;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/** Replaceable, versioned interpreter for permitted text. Implementations must treat text as data. */
public interface FinancialTextInterpreter {
    enum Sentiment { POSITIVE, NEGATIVE, NEUTRAL, MIXED, CONDITIONAL, UNCERTAIN, UNAVAILABLE }
    enum Assertion { REPORTED, PROPOSED, CONDITIONAL, NEGATED, ATTRIBUTED, RUMOUR, DENIAL }
    enum Materiality { POTENTIALLY_MATERIAL, NON_MATERIAL, UNRESOLVED }
    enum Severity { DISRUPTION_REPORTED, EXPOSURE_POSSIBLE, NONE_DESCRIBED, UNRESOLVED }
    enum Urgency { CURRENT_OPERATION, CONTINGENT, NO_DEADLINE_STATED, UNRESOLVED }

    enum Component {
        PERFORMANCE(Kind.CORPORATE_DISCLOSURE), GUIDANCE(Kind.CORPORATE_DISCLOSURE), CONTRACT(Kind.CORPORATE_DISCLOSURE),
        REGULATION(Kind.REGULATORY_RULE), POLICY(Kind.FISCAL_MEASURE), GOVERNANCE(Kind.CORPORATE_DISCLOSURE),
        RESTRUCTURING(Kind.CORPORATE_DISCLOSURE), FINANCING(Kind.CORPORATE_DISCLOSURE), SUPPLY(Kind.INTERNATIONAL_DEVELOPMENT),
        OPERATIONS(Kind.CORPORATE_DISCLOSURE), PRODUCT(Kind.CORPORATE_DISCLOSURE), LEGAL(Kind.REGULATORY_RULE),
        DEMAND(Kind.SECTOR_DEVELOPMENT), INPUT_COST(Kind.SECTOR_DEVELOPMENT), ADMINISTRATION(Kind.CORPORATE_DISCLOSURE);

        private final Kind kind;
        Component(Kind kind) { this.kind = kind; }
        public Kind kind() { return kind; }
    }

    /** UTF-16 offsets into the original field. No raw excerpts are required in consumer results. */
    record Span(TextField field, int start, int end) {
        public Span {
            java.util.Objects.requireNonNull(field);
            if (start < 0 || end <= start) throw new IllegalArgumentException("Invalid text span");
        }
    }

    record Claim(String subject, Span mention, Span clause, Optional<Span> commentator, Optional<Span> mentionedEntity, Component component,
            Optional<String> segment, Assertion assertion, Sentiment sentiment, Materiality materiality,
            Severity severity, Urgency urgency, Optional<Channel> channel, String meaning) { }

    String version();
    Set<String> languages();
    List<Claim> interpret(TextField field, String text);

    /**
     * Anchored English fixture grammar. It recognizes a subject and a supported predicate, with explicit
     * modality and attribution. Unmatched clauses have no interpretation. No external model or execution.
     */
    final class FixtureEnglish implements FinancialTextInterpreter {
        private static final Pattern SENTENCE = Pattern.compile("[^;\\n.!?]+");
        private static final Pattern ATTRIBUTED = Pattern.compile(
                "(?i)^([\\p{L}][\\p{L}0-9 &'-]{0,59}) (?:said|wrote|argued): +");
        private static final Pattern SUBJECT = Pattern.compile(
                "(?iu)([\\p{L}][\\p{L}0-9 &'-]{0,79})(?: \\[segment ([a-z0-9-]{1,32})\\])?");
        private static final Pattern PREAMBLE = Pattern.compile("(?i)^(?:however, |but |while |and )");
        private static final Pattern CONNECTOR = Pattern.compile("(?i)\\s*,?\\s+(?:but|while|whereas)\\s+");
        private static final Pattern COUNTERPARTY = Pattern.compile(
                "(?iu)^(.+ (?:contract|order)) with ([\\p{L}][\\p{L}0-9 &'-]{0,79})$");
        private static final Pattern MODAL = Pattern.compile(
                "(?i)^(did not|denied|may|could|proposed to|was rumoured to|would if approved) +");
        private record Rule(Component component, Pattern predicate, Sentiment sentiment, Channel channel,
                Severity severity, Urgency urgency) { }

        private static final List<Rule> RULES = List.of(
                rule(Component.PERFORMANCE, "reported higher (?:revenue|profit)(?: than last year)?|reported improved results",
                        Sentiment.POSITIVE, Channel.EARNINGS),
                rule(Component.PERFORMANCE, "reported lower (?:revenue|profit)(?: than last year)?|reported a loss",
                        Sentiment.NEGATIVE, Channel.EARNINGS),
                rule(Component.GUIDANCE, "raised its (?:earnings )?guidance|raise its guidance|improved its outlook",
                        Sentiment.POSITIVE, Channel.EARNINGS),
                rule(Component.GUIDANCE, "cut its (?:earnings )?guidance|weakened its outlook|cut its outlook",
                        Sentiment.NEGATIVE, Channel.EARNINGS),
                rule(Component.GUIDANCE, "kept its (?:earnings )?guidance unchanged", Sentiment.NEUTRAL, Channel.EARNINGS),
                rule(Component.CONTRACT, "won a major contract|win a major contract|signed a major order", Sentiment.POSITIVE, Channel.EARNINGS),
                rule(Component.CONTRACT, "lost a major contract|lose a major contract|cancelled a major order",
                        Sentiment.NEGATIVE, Channel.EARNINGS),
                rule(Component.REGULATION, "faced new restrictions|issued a compliance order", Sentiment.UNCERTAIN, Channel.REGULATORY_CONSTRAINTS),
                rule(Component.POLICY, "announced a new policy|changed its trade policy", Sentiment.UNCERTAIN, Channel.REGULATORY_CONSTRAINTS),
                rule(Component.GOVERNANCE, "appointed a new director|replaced its chief executive", Sentiment.UNCERTAIN, null),
                rule(Component.RESTRUCTURING, "announced a merger|announce a merger|proposed a restructuring", Sentiment.UNCERTAIN, null),
                rule(Component.FINANCING, "received a credit downgrade", Sentiment.NEGATIVE, Channel.DISCOUNT_RATES),
                rule(Component.FINANCING, "received a credit upgrade|secured new financing", Sentiment.POSITIVE, Channel.DISCOUNT_RATES),
                disruption(Component.SUPPLY, "reported a supply disruption|faced a supply disruption", Channel.EARNINGS),
                disruption(Component.OPERATIONS, "halted production|halt production|halting production|halted operations", Channel.EARNINGS),
                rule(Component.OPERATIONS, "resumed production|restored operations", Sentiment.POSITIVE, Channel.EARNINGS),
                rule(Component.PRODUCT, "received product approval", Sentiment.POSITIVE, Channel.EARNINGS),
                disruption(Component.PRODUCT, "issued a product recall", Channel.EARNINGS),
                rule(Component.LEGAL, "faced an official investigation|faced a legal dispute", Sentiment.UNCERTAIN, Channel.REGULATORY_CONSTRAINTS),
                rule(Component.DEMAND, "reported rising demand|reported higher demand", Sentiment.POSITIVE, Channel.GROWTH),
                rule(Component.DEMAND, "reported falling demand|reported lower demand", Sentiment.NEGATIVE, Channel.GROWTH),
                rule(Component.INPUT_COST, "faced higher fuel costs|faced higher input costs", Sentiment.NEGATIVE, Channel.ENERGY_IMPORT_COSTS),
                rule(Component.INPUT_COST, "benefited from higher selling prices|benefited from lower fuel costs",
                        Sentiment.POSITIVE, Channel.ENERGY_IMPORT_COSTS),
                rule(Component.ADMINISTRATION, "published its routine (?:agm|meeting) notice",
                        Sentiment.NEUTRAL, null));

        private final Set<Component> supported;

        public FixtureEnglish(Set<Component> supported) { this.supported = Set.copyOf(supported); }

        @Override public String version() { return "fixture-english-v1"; }
        @Override public Set<String> languages() { return Set.of("en"); }

        @Override public List<Claim> interpret(TextField field, String text) {
            var result = new ArrayList<Claim>();
            var sentences = SENTENCE.matcher(text);
            while (sentences.find() && result.size() < 64) {
                int start = sentences.start();
                var sentence = sentences.group();
                var connector = CONNECTOR.matcher(sentence);
                int from = 0;
                Optional<Claim> preceding = Optional.empty();
                while (connector.find() && result.size() < 64) {
                    preceding = parse(field, sentence.substring(from, connector.start()), start + from, preceding);
                    preceding.ifPresent(result::add);
                    from = connector.end();
                }
                if (result.size() < 64) parse(field, sentence.substring(from), start + from, preceding).ifPresent(result::add);
            }
            return List.copyOf(result);
        }

        private Optional<Claim> parse(TextField field, String input, int offset, Optional<Claim> preceding) {
            String text = input.strip();
            if (text.isEmpty()) return Optional.empty();
            int start = offset + input.indexOf(text);
            int end = start + text.length();
            var preamble = PREAMBLE.matcher(text);
            if (preamble.find()) {
                text = text.substring(preamble.end());
                start += preamble.end();
            }
            var quoted = ATTRIBUTED.matcher(text);
            Optional<Span> voice = Optional.empty();
            if (quoted.find()) {
                voice = Optional.of(new Span(field, start, start + quoted.end(1)));
                text = text.substring(quoted.end());
                start += quoted.end();
            }
            var clause = new Span(field, offset + input.indexOf(input.strip()), end);
            if (preceding.isPresent() && voice.isEmpty()) voice = preceding.orElseThrow().commentator();
            // Try bounded whole-token subject prefixes, and require a complete supported predicate.
            for (int split = text.indexOf(' '); split > 0 && split <= 123; split = text.indexOf(' ', split + 1)) {
                var subject = SUBJECT.matcher(text.substring(0, split));
                if (!subject.matches()) continue;
                var predicate = text.substring(split + 1);
                var party = COUNTERPARTY.matcher(predicate);
                boolean hasParty = party.matches();
                var parsed = predicate(hasParty ? party.group(1) : predicate);
                if (parsed.isPresent()) {
                    int predicateStart = start + split + 1;
                    var mention = hasParty ? Optional.of(new Span(field, predicateStart + party.start(2), predicateStart + party.end(2)))
                            : Optional.<Span>empty();
                    return Optional.of(claim(subject.group(1), new Span(field, start, start + subject.end(1)),
                            clause, voice, mention, Optional.ofNullable(subject.group(2)), parsed.orElseThrow()));
                }
            }
            if (preceding.isEmpty()) return Optional.empty();
            var prior = preceding.orElseThrow();
            var reporter = voice;
            return predicate(text).map(phrase -> claim(prior.subject(), prior.mention(), clause, reporter, Optional.empty(), prior.segment(), phrase));
        }

        private static Claim claim(String subject, Span mention, Span clause, Optional<Span> voice,
                Optional<Span> mentioned, Optional<String> segment, Phrase phrase) {
            var rule = phrase.rule();
            Assertion assertion = phrase.assertion() == Assertion.REPORTED && voice.isPresent()
                    ? Assertion.ATTRIBUTED : phrase.assertion();
            boolean definite = assertion == Assertion.REPORTED;
            var materiality = !definite ? Materiality.UNRESOLVED
                    : rule.component() == Component.ADMINISTRATION ? Materiality.NON_MATERIAL : Materiality.POTENTIALLY_MATERIAL;
            var urgency = definite ? rule.urgency() : assertion == Assertion.PROPOSED || assertion == Assertion.CONDITIONAL
                    ? Urgency.CONTINGENT : Urgency.UNRESOLVED;
            return new Claim(subject, mention, clause, voice, mentioned, rule.component(), segment, assertion, sentiment(assertion, rule.sentiment()),
                    materiality, definite ? rule.severity() : Severity.UNRESOLVED, urgency,
                    Optional.ofNullable(rule.channel()), phrase.meaning());
        }

        private record Phrase(Rule rule, Assertion assertion, String meaning) { }

        private Optional<Phrase> predicate(String input) {
            String text = input.toLowerCase(Locale.ROOT);
            Assertion assertion = Assertion.REPORTED;
            var modifier = MODAL.matcher(text);
            if (modifier.find()) {
                assertion = switch (modifier.group(1)) {
                    case "did not" -> Assertion.NEGATED;
                    case "denied" -> Assertion.DENIAL;
                    case "proposed to" -> Assertion.PROPOSED;
                    case "was rumoured to" -> Assertion.RUMOUR;
                    default -> Assertion.CONDITIONAL;
                };
                text = text.substring(modifier.end());
            }
            if (text.endsWith(" if approved")) {
                text = text.substring(0, text.length() - " if approved".length());
                if (assertion == Assertion.REPORTED) assertion = Assertion.CONDITIONAL;
            }
            for (var rule : RULES) {
                if (supported.contains(rule.component()) && rule.predicate().matcher(text).matches()) {
                    String concept = rule.component() == Component.PERFORMANCE
                            ? text.contains("revenue") ? "revenue" : text.contains("profit") || text.contains("loss") ? "profit" : "results"
                            : rule.component().name();
                    return Optional.of(new Phrase(rule, assertion, concept + ":" + rule.sentiment().name()));
                }
            }
            return Optional.empty();
        }

        private static Sentiment sentiment(Assertion assertion, Sentiment sentiment) {
            return switch (assertion) {
                case REPORTED -> sentiment;
                case PROPOSED, CONDITIONAL -> Sentiment.CONDITIONAL;
                case NEGATED, ATTRIBUTED, RUMOUR, DENIAL -> Sentiment.UNCERTAIN;
            };
        }

        private static Rule rule(Component component, String predicate, Sentiment sentiment, Channel channel) {
            return new Rule(component, Pattern.compile(predicate), sentiment, channel, Severity.NONE_DESCRIBED, Urgency.NO_DEADLINE_STATED);
        }

        private static Rule disruption(Component component, String predicate, Channel channel) {
            return new Rule(component, Pattern.compile(predicate), Sentiment.NEGATIVE, channel,
                    Severity.DISRUPTION_REPORTED, Urgency.CURRENT_OPERATION);
        }
    }
}
