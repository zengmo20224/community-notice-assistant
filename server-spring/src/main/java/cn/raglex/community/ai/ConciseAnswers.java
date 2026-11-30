package cn.raglex.community.ai;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import static cn.raglex.community.ai.QuestionLanguage.*;

/** Conservative presentation of verified clauses; do not let a rewrite invent facts. */
final class ConciseAnswers {
    private static final Pattern SENTENCE = Pattern.compile("[^。！？!?\\r\\n]+[。！？!?]*");
    // Only a complete, independently scoped lost-document remedy may be deferred from a materials answer.
    private static final Pattern LOST_DOCUMENT_REMEDY = Pattern.compile(
        "^[\\p{IsHan}]{1,18}(?:遗失|丢失|丢了)(?:的居民)?[，,]?可(?:以)?(?:在|到)[\\p{IsHan}]{1,20}免费补领[。！？]?$|"
        + "^[\\p{IsHan}]{1,18}(?:遗失|丢失|丢了)(?:的居民)?[，,]?可(?:以)?(?:在|到)[\\p{IsHan}]{1,20}补领[。！？]?$");

    private static final Pattern LOSS = Pattern.compile("遗失|丢失|丢了");

    private ConciseAnswers() {}

    static String paragraph(String quote, Intent intent, List<Intent> allIntents) {
        if (BriefEvidence.hasQuotedText(quote)) return quote;
        List<String> sentences = SENTENCE.matcher(quote).results().map(match -> match.group().strip()).toList();
        if (sentences.size() <= 1) return quote;
        boolean materialsOnly = intent == Intent.MATERIALS && allIntents.equals(List.of(Intent.MATERIALS));
        boolean hasMaterialRequirement = sentences.stream().anyMatch(s -> Intent.MATERIALS.evidence.matcher(s).find());
        var kept = new ArrayList<String>();
        for (String sentence : sentences) {
            if (intent != null && !intent.evidence.matcher(sentence).find() && BriefEvidence.nonActionableCourtesy(sentence)) continue;
            if (materialsOnly && hasMaterialRequirement && independentlyScopedRemedy(sentence)
                    && replacementClauses(quote,reissueDocuments(sentence)).equals(List.of(sentence))) continue;
            // Unknown context, conditions, negation, and exceptions are retained verbatim or via controlled rewrites.
            kept.add(BriefEvidence.spoken(sentence));
        }
        if (kept.isEmpty()) return quote;
        return String.join("", kept);
    }

    private static boolean independentlyScopedRemedy(String sentence) {
        if (!LOST_DOCUMENT_REMEDY.matcher(sentence).matches() || reissueDocuments(sentence).size() != 1) return false;
        return !QUALIFIED.matcher(sentence).find();
    }

    static String general(String quote) {
        return paragraph(quote, null, List.of());
    }

    // Keep adjacent explicit restrictions referring to the same remedy. A new lost-document remedy
    // for another document ends the group, so its conditions cannot migrate to the requested form.
    static List<String> replacementClauses(String quote, Set<String> requested) {
        if (BriefEvidence.hasQuotedText(quote)) {
            return reissueDocuments(quote).equals(requested) && Intent.REISSUE.evidence.matcher(quote).find()
                ? List.of(quote) : List.of();
        }
        var clauses = SENTENCE.matcher(quote).results().map(m -> m.group().strip()).toList();
        var selected = new ArrayList<String>();
        boolean active = false;
        for (var clause : clauses) {
            boolean remedy = Intent.REISSUE.evidence.matcher(clause).find()
                && reissueDocuments(clause).equals(requested);
            if (remedy) {
                selected.add(clause);
                active = true;
            } else if (active) {
                var mentioned = reissueDocuments(clause);
                // Only a clearly distinct lost-document topic ends the current group.
                if (LOSS.matcher(clause).find() && Intent.REISSUE.evidence.matcher(clause).find()
                        && !mentioned.isEmpty() && Collections.disjoint(mentioned,requested)) {
                    active = false;
                } else if (!BriefEvidence.nonActionableCourtesy(clause)) {
                    selected.add(clause);
                }
            }
        }
        return List.copyOf(selected);
    }
    static String replacement(String sentence) {
        return BriefEvidence.spoken(sentence);
    }
}
