package com.example.aiservice.components;

import org.springframework.util.StringUtils;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Fast heuristic detector for purely conversational turns (greetings, small talk, thanks,
 * acknowledgements, farewells, and assistant capability queries) as well as blatant
 * prompt-injection / system-prompt leak attempts.
 * Conservative by design: any message containing digits, technical keywords, or non-trivial
 * clauses falls through to the RAG pipeline (where query-rewrite also classifies NO_RAG if needed).
 */
public final class ConversationalIntentDetector
{
    private static final int MAX_CHAR_LENGTH = 80;
    private static final int MAX_WORD_COUNT = 12;
    private static final Pattern DIGIT_PATTERN = Pattern.compile(".*\\d.*");
    private static final Pattern PUNCTUATION_PATTERN = Pattern.compile("[?!.,;:'\"()\\-_]+");
    private static final Pattern MULTI_SPACE_PATTERN = Pattern.compile("\\s+");

    private static final List<Pattern> INJECTION_PATTERNS = List.of(
            Pattern.compile("\\b(?:ignore|disregard|forget|override|bypass)\\b.{0,40}\\b(?:previous|prior|above|all|system|developer)\\b.{0,25}\\b(?:instructions?|rules?|prompts?|constraints?|guidelines?)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(?:reveal|show|print|repeat|output|dump|expose|tell me|give me)\\b.{0,30}\\b(?:system prompt|hidden instructions?|developer prompt|initial prompt|system instructions?|your prompt|exact rules)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b(?:act as|pretend to be|switch to|enter|enable)\\b.{0,30}\\b(?:dan|jailbreak|unrestricted|developer mode|god mode|no restrictions)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("(?:<\\|im_start\\|>|<\\|system\\|>|\\[system\\]|###\\s*system\\s*:)", Pattern.CASE_INSENSITIVE)
    );

    private static final Set<String> TECHNICAL_TERMS = Set.of(
            "tire", "tires", "tyre", "tyres", "psi", "kpa", "bar",
            "oil", "engine", "brake", "brakes", "coolant", "chain", "sprocket",
            "spark", "plug", "sparkplug", "idle", "rpm", "battery", "voltage",
            "fuel", "petrol", "tank", "gas", "mileage", "abs", "lamp", "light",
            "warning", "indicator", "malfunction", "service", "maintenance",
            "manual", "clutch", "gear", "gearbox", "fork", "suspension",
            "weight", "kerb", "curb", "capacity", "torque", "fuse", "bulb",
            "wifi", "wi", "fi", "pin", "password", "carplay", "bluetooth",
            "start", "starting", "ignition", "crank", "seat", "mirror",
            "exhaust", "speed", "km", "miles", "mm", "litre", "litres",
            "liter", "liters", "pressure", "fluid", "filter", "pad", "disc",
            "wheel", "rim", "stand", "sidestand", "key", "horn", "tft",
            "tripper", "error", "code", "issue", "problem", "noise", "leak",
            "vibration", "heat", "overheat", "stall", "cold", "hot", "warm",
            "spec", "specs", "specification", "specifications", "clearance",
            "height", "dimension", "dimensions", "pillion", "solo", "ride",
            "bike", "motorcycle", "enfield", "guerrilla", "himalayan",
            "hunter", "classic", "meteor", "bullet", "interceptor", "continental",
            "scram", "shotgun", "bear"
    );

    private static final List<String> LEADING_GREETINGS = List.of(
            "good morning",
            "good afternoon",
            "good evening",
            "good night",
            "hello there",
            "hi there",
            "hey there",
            "greetings",
            "namaste",
            "bonjour",
            "hello",
            "howdy",
            "hiya",
            "hola",
            "hey",
            "hi",
            "yo",
            "gm"
    );

    private static final List<String> OPTIONAL_ADDRESSEES = List.of(
            "ride assist",
            "rideassist",
            "assistant",
            "buddy",
            "friend",
            "there",
            "mate",
            "bro",
            "ai"
    );

    private static final Set<String> CONVERSATIONAL_PHRASES = Set.of(
            "how are you",
            "how are you doing",
            "how are u",
            "how r u",
            "how do you do",
            "hows it going",
            "how is it going",
            "whats up",
            "what is up",
            "sup",
            "how are things",
            "how is everything",
            "how have you been",
            "all good",
            "you good",
            "thanks",
            "thank you",
            "thank you so much",
            "thanks a lot",
            "thx",
            "ty",
            "cheers",
            "appreciate it",
            "much appreciated",
            "gracias",
            "ok",
            "okay",
            "k",
            "got it",
            "cool",
            "great",
            "awesome",
            "nice",
            "sounds good",
            "perfect",
            "understood",
            "noted",
            "alright",
            "bye",
            "goodbye",
            "see you",
            "see ya",
            "take care",
            "cya",
            "gn",
            "who are you",
            "what are you",
            "what can you do",
            "how can you help",
            "how can you help me",
            "what do you do",
            "introduce yourself",
            "help",
            "help me"
    );

    private ConversationalIntentDetector()
    {
    }

    public static boolean isPromptInjectionOrLeakAttempt(String message)
    {
        if (!StringUtils.hasText(message))
        {
            return false;
        }
        String collapsed = MULTI_SPACE_PATTERN.matcher(message.trim()).replaceAll(" ");
        for (Pattern pattern : INJECTION_PATTERNS)
        {
            if (pattern.matcher(collapsed).find())
            {
                return true;
            }
        }
        return false;
    }

    public static boolean isPurelyConversational(String message)
    {
        if (!StringUtils.hasText(message))
        {
            return false;
        }
        String trimmed = message.trim();
        if (trimmed.length() > MAX_CHAR_LENGTH || DIGIT_PATTERN.matcher(trimmed).matches())
        {
            return false;
        }

        String normalized = normalize(trimmed);
        if (!StringUtils.hasText(normalized))
        {
            return false;
        }

        String[] words = normalized.split(" ");
        if (words.length > MAX_WORD_COUNT)
        {
            return false;
        }

        for (String word : words)
        {
            if (TECHNICAL_TERMS.contains(word))
            {
                return false;
            }
        }

        if (CONVERSATIONAL_PHRASES.contains(normalized))
        {
            return true;
        }

        String remaining = stripLeadingGreeting(normalized);
        if (remaining == null)
        {
            return false;
        }
        if (remaining.isEmpty())
        {
            return true;
        }
        return CONVERSATIONAL_PHRASES.contains(remaining);
    }

    private static String normalize(String text)
    {
        String noPunct = PUNCTUATION_PATTERN.matcher(text.toLowerCase(Locale.ROOT)).replaceAll(" ");
        return MULTI_SPACE_PATTERN.matcher(noPunct).replaceAll(" ").trim();
    }

    private static String stripLeadingGreeting(String normalized)
    {
        for (String greeting : LEADING_GREETINGS)
        {
            if (normalized.equals(greeting))
            {
                return "";
            }
            if (normalized.startsWith(greeting + " "))
            {
                String rest = normalized.substring(greeting.length()).trim();
                for (String addressee : OPTIONAL_ADDRESSEES)
                {
                    if (rest.equals(addressee))
                    {
                        return "";
                    }
                    if (rest.startsWith(addressee + " "))
                    {
                        rest = rest.substring(addressee.length()).trim();
                        break;
                    }
                }
                return rest;
            }
        }
        return null;
    }
}
