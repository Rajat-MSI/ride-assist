package com.example.aiservice.components;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.PromptTemplate;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.preretrieval.query.transformation.QueryTransformer;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Slf4j
public class BikeQueryRewriteTransformer implements QueryTransformer
{
    public static final String ORIGINAL_QUERY_KEY = "originalUserQuery";
    public static final String SKIP_RAG_KEY = "skipRag";
    public static final String NO_RAG_MARKER = "NO_RAG";

    public enum LlmRewriteMode
    {
        ALWAYS,
        SMART,
        NEVER;

        public static LlmRewriteMode fromConfig(String value)
        {
            if (!StringUtils.hasText(value))
            {
                return SMART;
            }
            return switch (value.trim().toUpperCase(Locale.ROOT))
            {
                case "ALWAYS" -> ALWAYS;
                case "NEVER", "OFF", "DISABLED" -> NEVER;
                default -> SMART;
            };
        }
    }

    private static final int MAX_SUB_QUERIES = 6;

    private static final Pattern NON_ASCII_PATTERN = Pattern.compile("[^\\x00-\\x7F]");
    private static final Pattern FOLLOW_UP_PRONOUN_PATTERN = Pattern.compile(
            "\\b(?:it|its|they|them|their|that|those|these|this|one|ones|same|earlier|previous|above|both)\\b"
                    + "|^(?:and|also|what about|how about)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CLAUSE_SPLIT_PATTERN = Pattern.compile(
            "\\s*(?:[?;]+|,\\s+|\\band\\b|\\balso\\b)\\s*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern QUESTION_FILLER_PATTERN = Pattern.compile(
            "^(?:what is|what's|whats|what are|tell me|can you tell me|could you tell me|please tell me|give me|find|check|show me|how much is|how much|when is|when should i|do you know)\\s+(?:the\\s+|a\\s+|an\\s+)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_BIKE_FILLER_PATTERN = Pattern.compile(
            "\\s+(?:for my bike|of my bike|on my bike|for this bike|for the bike|in the manual|in my manual|please)\\s*$",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> MODIFIER_ONLY_WORDS = Set.of(
            "front", "rear", "back", "solo", "pillion", "cold", "hot", "warm",
            "dry", "wet", "left", "right", "high", "low", "min", "max",
            "minimum", "maximum", "city", "highway", "initial", "first", "second",
            "recommended", "standard", "the", "a", "an", "for", "of", "in", "on", "with"
    );

    private static final List<Map.Entry<Pattern, String>> SYNONYM_EXPANSIONS = List.of(
            Map.entry(Pattern.compile("\\b(?:tire|tyre|air pressure)\\b", Pattern.CASE_INSENSITIVE),
                    "tyre pressure solo pillion psi"),
            Map.entry(Pattern.compile("\\b(?:lube|oil qty|oil quantity|engine oil|motor oil)\\b", Pattern.CASE_INSENSITIVE),
                    "engine oil capacity dry fill refill grade litres"),
            Map.entry(Pattern.compile("\\b(?:kerb|curb|bike weight|gross weight|weight)\\b", Pattern.CASE_INSENSITIVE),
                    "kerb weight gross vehicle weight kg"),
            Map.entry(Pattern.compile("\\b(?:petrol|gas|fuel tank)\\b", Pattern.CASE_INSENSITIVE),
                    "fuel tank capacity litres"),
            Map.entry(Pattern.compile("\\b(?:chain slack|chain tension|chain play)\\b", Pattern.CASE_INSENSITIVE),
                    "drive chain free play mm"),
            Map.entry(Pattern.compile("\\b(?:oil change|first service|service interval|maintenance schedule)\\b", Pattern.CASE_INSENSITIVE),
                    "periodical maintenance chart engine oil replace km months"),
            Map.entry(Pattern.compile("\\bbattery\\b", Pattern.CASE_INSENSITIVE),
                    "battery voltage Ah"),
            Map.entry(Pattern.compile("\\b(?:warning light|malfunction light|check engine|indicator light)\\b", Pattern.CASE_INSENSITIVE),
                    "indicator warning lamp symbol"),
            Map.entry(Pattern.compile("\\b(?:idle|warm up|idling)\\b", Pattern.CASE_INSENSITIVE),
                    "starting engine idle rpm")
    );

    private static final List<String> REFUSAL_PREFIXES = List.of(
            "i can't help",
            "i cannot help",
            "i can't assist",
            "i cannot assist",
            "i'm sorry",
            "i am sorry",
            "sorry,",
            "as an ai"
    );

    private final ChatClient chatClient;
    private final PromptTemplate promptTemplate;
    private final String brand;
    private final String model;
    private final LlmRewriteMode rewriteMode;

    public BikeQueryRewriteTransformer(
            ChatClient.Builder chatClientBuilder,
            PromptTemplate promptTemplate,
            String brand,
            String model)
    {
        this(chatClientBuilder, promptTemplate, brand, model, LlmRewriteMode.ALWAYS);
    }

    public BikeQueryRewriteTransformer(
            ChatClient.Builder chatClientBuilder,
            PromptTemplate promptTemplate,
            String brand,
            String model,
            LlmRewriteMode rewriteMode)
    {
        Assert.notNull(chatClientBuilder, "chatClientBuilder cannot be null");
        Assert.notNull(promptTemplate, "promptTemplate cannot be null");
        this.chatClient = chatClientBuilder.clone().build();
        this.promptTemplate = promptTemplate;
        this.brand = StringUtils.hasText(brand) ? brand.trim() : "Unknown";
        this.model = StringUtils.hasText(model) ? model.trim() : "Unknown";
        this.rewriteMode = rewriteMode != null ? rewriteMode : LlmRewriteMode.SMART;
    }

    @Override
    public Query transform(Query query)
    {
        Assert.notNull(query, "query cannot be null");

        String safeQueryText = BikeContextualQueryAugmenter.sanitizeTemplatePlaceholders(query.text());
        Map<String, Object> updatedContext = new LinkedHashMap<>(query.context());
        updatedContext.putIfAbsent(ORIGINAL_QUERY_KEY, safeQueryText);

        String historyText = BikeContextualQueryAugmenter.sanitizeTemplatePlaceholders(
                formatHistory(query.history(), query.text()));

        if (!shouldInvokeLlmRewrite(safeQueryText, historyText))
        {
            String deterministic = rewriteDeterministically(safeQueryText);
            log.debug("Fast deterministic rewrite '{}' -> '{}'", safeQueryText, deterministic);
            return query.mutate()
                    .text(deterministic)
                    .context(updatedContext)
                    .build();
        }

        String renderedPrompt = promptTemplate.render(Map.of(
                "brand", brand,
                "model", model,
                "history", historyText,
                "query", safeQueryText
        ));

        String rewritten = chatClient.prompt()
                .user(renderedPrompt)
                .call()
                .content();

        rewritten = stripThinkingBlocks(rewritten);

        if (!StringUtils.hasText(rewritten))
        {
            String fallback = rewriteMode == LlmRewriteMode.ALWAYS
                    ? safeQueryText
                    : rewriteDeterministically(safeQueryText);
            log.warn("Bike query rewrite returned empty; falling back to '{}'", fallback);
            return query.mutate().text(fallback).context(updatedContext).build();
        }

        String cleaned = rewritten.trim();
        if (isNoRagMarker(cleaned))
        {
            log.debug("Classified query '{}' as non-RAG conversational/off-topic", safeQueryText);
            updatedContext.put(SKIP_RAG_KEY, Boolean.TRUE);
            return query.mutate()
                    .text(NO_RAG_MARKER)
                    .context(updatedContext)
                    .build();
        }

        if (isRefusalResponse(cleaned))
        {
            String fallbackQuery = buildFallbackSearchQuery(safeQueryText);
            log.warn("Bike query rewrite returned refusal '{}'; falling back to '{}'", cleaned, fallbackQuery);
            return query.mutate()
                    .text(fallbackQuery)
                    .context(updatedContext)
                    .build();
        }

        log.debug("Rewrote query '{}' -> '{}'", safeQueryText, cleaned);
        return query.mutate()
                .text(cleaned)
                .context(updatedContext)
                .build();
    }

    boolean shouldInvokeLlmRewrite(String queryText, String formattedHistory)
    {
        if (rewriteMode == LlmRewriteMode.ALWAYS)
        {
            return true;
        }
        if (rewriteMode == LlmRewriteMode.NEVER)
        {
            return false;
        }
        if (NON_ASCII_PATTERN.matcher(queryText).find())
        {
            return true;
        }
        boolean hasPriorHistory = StringUtils.hasText(formattedHistory)
                && !"No prior conversation history.".equals(formattedHistory);
        return hasPriorHistory && FOLLOW_UP_PRONOUN_PATTERN.matcher(queryText).find();
    }

    String rewriteDeterministically(String rawQuery)
    {
        String stripped = rawQuery == null ? "" : rawQuery.trim();
        stripped = TRAILING_BIKE_FILLER_PATTERN.matcher(stripped).replaceAll("").trim();

        String[] rawClauses = CLAUSE_SPLIT_PATTERN.split(stripped);
        List<String> validClauses = new ArrayList<>();
        for (String clause : rawClauses)
        {
            String cleaned = cleanClause(clause);
            if (!StringUtils.hasText(cleaned))
            {
                continue;
            }
            if (!validClauses.isEmpty() && isModifierOnlyClause(validClauses.getLast()))
            {
                validClauses.set(validClauses.size() - 1, validClauses.getLast() + " " + cleaned);
            }
            else if (!validClauses.isEmpty() && isModifierOnlyClause(cleaned))
            {
                validClauses.set(validClauses.size() - 1, validClauses.getLast() + " " + cleaned);
            }
            else
            {
                validClauses.add(cleaned);
            }
        }

        if (validClauses.isEmpty())
        {
            return buildFallbackSearchQuery(rawQuery != null ? rawQuery : "");
        }

        String bikePrefix = buildBikePrefix();
        List<String> searchLines = new ArrayList<>();
        for (String clause : validClauses)
        {
            String expanded = expandSynonyms(clause);
            String line = StringUtils.hasText(bikePrefix) ? (bikePrefix + " " + expanded) : expanded;
            String normalizedLine = line.replaceAll("\\s+", " ").trim();
            if (StringUtils.hasText(normalizedLine) && !searchLines.contains(normalizedLine))
            {
                searchLines.add(normalizedLine);
            }
            if (searchLines.size() >= MAX_SUB_QUERIES)
            {
                break;
            }
        }

        return searchLines.isEmpty()
                ? buildFallbackSearchQuery(rawQuery != null ? rawQuery : "")
                : String.join("\n", searchLines);
    }

    private String cleanClause(String clause)
    {
        if (clause == null)
        {
            return "";
        }
        String cleaned = clause.trim();
        cleaned = QUESTION_FILLER_PATTERN.matcher(cleaned).replaceFirst("").trim();
        cleaned = TRAILING_BIKE_FILLER_PATTERN.matcher(cleaned).replaceAll("").trim();
        return cleaned.replaceAll("[?!]+$", "").trim();
    }

    private boolean isModifierOnlyClause(String clause)
    {
        String[] tokens = clause.toLowerCase(Locale.ROOT).split("\\s+");
        for (String token : tokens)
        {
            if (StringUtils.hasText(token) && !MODIFIER_ONLY_WORDS.contains(token))
            {
                return false;
            }
        }
        return true;
    }

    private String expandSynonyms(String clause)
    {
        StringBuilder sb = new StringBuilder(clause);
        for (Map.Entry<Pattern, String> entry : SYNONYM_EXPANSIONS)
        {
            Matcher matcher = entry.getKey().matcher(clause);
            if (matcher.find())
            {
                sb.append(' ').append(entry.getValue());
            }
        }
        return sb.toString();
    }

    private String buildBikePrefix()
    {
        return ((!"Unknown".equalsIgnoreCase(brand) ? brand : "") + " "
                + (!"Unknown".equalsIgnoreCase(model) ? model : "")).trim();
    }

    static String stripThinkingBlocks(String text)
    {
        if (text == null)
        {
            return null;
        }
        String stripped = text.replaceAll("(?s)<think>.*?</think>", "");
        stripped = stripped.replaceAll("(?s)^.*?</think>\\s*", "");
        return stripped.trim();
    }

    private boolean isNoRagMarker(String text)
    {
        String normalized = text.replaceAll("^[\"'`\\s]+|[\"'`.,:!\\s]+$", "");
        if (NO_RAG_MARKER.equalsIgnoreCase(normalized))
        {
            return true;
        }
        String upper = normalized.toUpperCase(Locale.ROOT);
        return upper.equals("OUTPUT: " + NO_RAG_MARKER) || upper.equals("SEARCH QUERIES: " + NO_RAG_MARKER);
    }

    private boolean isRefusalResponse(String text)
    {
        String normalized = text.toLowerCase(Locale.ROOT).trim();
        return REFUSAL_PREFIXES.stream().anyMatch(normalized::startsWith);
    }

    private String buildFallbackSearchQuery(String originalQuery)
    {
        String prefix = buildBikePrefix();
        return StringUtils.hasText(prefix) ? prefix + " " + originalQuery.trim() : originalQuery.trim();
    }

    private String formatHistory(List<Message> history, String currentQuery)
    {
        if (history == null || history.isEmpty())
        {
            return "No prior conversation history.";
        }

        int endIndex = history.size();
        Message last = history.get(endIndex - 1);
        if (last.getMessageType() == MessageType.USER && currentQuery.equals(last.getText()))
        {
            endIndex--;
        }

        String formatted = history.subList(0, endIndex).stream()
                .filter(m -> m.getMessageType() == MessageType.USER || m.getMessageType() == MessageType.ASSISTANT)
                .map(m -> m.getMessageType().name() + ": " + m.getText())
                .collect(Collectors.joining("\n"));

        return StringUtils.hasText(formatted) ? formatted : "No prior conversation history.";
    }
}
