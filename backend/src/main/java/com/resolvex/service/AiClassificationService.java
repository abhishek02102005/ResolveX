package com.resolvex.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resolvex.dto.AiDtos;
import com.resolvex.dto.KnowledgeDtos;
import com.resolvex.entity.Category;
import com.resolvex.enums.TicketPriority;
import com.resolvex.repository.CategoryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

@Service
public class AiClassificationService {

    private static final Logger logger = LoggerFactory.getLogger(AiClassificationService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    @Value("${app.gemini.api-key:}")
    private String geminiApiKey;

    private final CategoryRepository categoryRepository;
    private final KnowledgeBaseService knowledgeBaseService;

    public AiClassificationService(CategoryRepository categoryRepository,
                                   KnowledgeBaseService knowledgeBaseService) {
        this.categoryRepository = categoryRepository;
        this.knowledgeBaseService = knowledgeBaseService;
    }

    /**
     * Analyzes ticket title and description.
     * Calls Gemini REST API when GEMINI_API_KEY is configured, and falls back transparently
     * to a deterministic local heuristic classifier when unconfigured or on error.
     */
    public AiDtos.AiTicketAnalysisResponse analyzeTicket(AiDtos.AiTicketAnalysisRequest request) {
        String title = request.getTitle() != null ? request.getTitle() : "";
        String description = request.getDescription() != null ? request.getDescription() : "";
        String text = (title + " " + description).toLowerCase();

        AiDtos.AiTicketAnalysisResponse response;
        if (StringUtils.hasText(geminiApiKey)) {
            response = executeExternalAiAnalysis(title, description, text);
        } else {
            response = executeLocalRuleBasedAnalysis(title, description, text);
        }

        List<KnowledgeDtos.KnowledgeArticleDto> articles = knowledgeBaseService.searchArticles(extractKeywords(text));
        response.setRecommendedArticles(articles.stream().limit(3).toList());

        return response;
    }

    private AiDtos.AiTicketAnalysisResponse executeLocalRuleBasedAnalysis(String title, String description, String text) {
        AiDtos.AiTicketAnalysisResponse response = new AiDtos.AiTicketAnalysisResponse();
        response.setAiGenerated(false);

        List<Category> allCategories = categoryRepository.findByActiveTrue();

        TicketPriority priority = TicketPriority.MEDIUM;
        double confidence = 0.85;

        if (containsAny(text, "outage", "production down", "critical", "crash", "cluster down", "database lock", "ransomware", "data loss", "emergency", "severity 1")) {
            priority = TicketPriority.CRITICAL;
            confidence = 0.95;
        } else if (containsAny(text, "urgent", "high", "broken", "blocked", "fail", "error 500", "latency", "vpn disconnect", "slow response", "cannot work")) {
            priority = TicketPriority.HIGH;
            confidence = 0.88;
        } else if (containsAny(text, "request", "new monitor", "keyboard", "cable", "upgrade question", "inquiry", "how to", "documentation", "minor")) {
            priority = TicketPriority.LOW;
            confidence = 0.90;
        }
        response.setSuggestedPriority(priority);

        Category matchedCategory = null;
        if (containsAny(text, "laptop", "monitor", "dock", "keyboard", "mouse", "battery", "trackpad", "screen", "headset", "hardware")) {
            matchedCategory = findCategoryLike(allCategories, "Hardware");
        } else if (containsAny(text, "vpn", "wifi", "wi-fi", "network", "dns", "firewall", "ip", "connection", "broadband", "router")) {
            matchedCategory = findCategoryLike(allCategories, "Network");
        } else if (containsAny(text, "aws", "gcp", "azure", "docker", "kubernetes", "database", "replica", "cloud", "server", "rds", "s3")) {
            matchedCategory = findCategoryLike(allCategories, "Cloud");
        } else if (containsAny(text, "sso", "okta", "saml", "password", "login", "auth", "permission", "access", "2fa", "mfa", "credential")) {
            matchedCategory = findCategoryLike(allCategories, "Security", "Access");
        } else if (containsAny(text, "billing", "invoice", "payment", "seat", "charge", "subscription", "contract", "price", "refund")) {
            matchedCategory = findCategoryLike(allCategories, "Billing");
        } else if (containsAny(text, "bug", "defect", "exception", "nullpointer", "stacktrace", "regression", "ui glitched", "crash")) {
            matchedCategory = findCategoryLike(allCategories, "Bug");
        }

        if (matchedCategory == null && !allCategories.isEmpty()) {
            matchedCategory = allCategories.get(0);
        }

        if (matchedCategory != null) {
            response.setSuggestedCategoryId(matchedCategory.getId());
            response.setSuggestedCategoryName(matchedCategory.getName());
        }

        response.setSummary(generateIntelligentSummary(title, description));
        response.setConfidence(confidence);

        return response;
    }

    private AiDtos.AiTicketAnalysisResponse executeExternalAiAnalysis(String title, String description, String text) {
        try {
            List<Category> allCategories = categoryRepository.findByActiveTrue();
            String categoryNames = String.join(", ", allCategories.stream().map(Category::getName).toList());
            String prompt = "Classify this IT service ticket into one of these categories: [" + categoryNames
                    + "] and priority [LOW, MEDIUM, HIGH, CRITICAL]. Return strict JSON with keys: category, priority, summary. "
                    + "Title: " + title + "\nDescription: " + description;

            String payload = MAPPER.writeValueAsString(Map.of(
                    "contents", List.of(Map.of("parts", List.of(Map.of("text", prompt)))),
                    "generationConfig", Map.of("responseMimeType", "application/json")
            ));

            URI uri = URI.create("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=" + geminiApiKey.trim());
            HttpRequest httpRequest = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload))
                    .build();

            HttpResponse<String> httpResponse = HTTP_CLIENT.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (httpResponse.statusCode() >= 200 && httpResponse.statusCode() < 300) {
                JsonNode root = MAPPER.readTree(httpResponse.body());
                String rawJson = root.path("candidates").path(0).path("content").path("parts").path(0).path("text").asText("");
                if (StringUtils.hasText(rawJson)) {
                    JsonNode parsed = MAPPER.readTree(rawJson);
                    AiDtos.AiTicketAnalysisResponse res = executeLocalRuleBasedAnalysis(title, description, text);
                    String catText = parsed.path("category").asText("");
                    Category matched = findCategoryLike(allCategories, catText);
                    if (matched != null) {
                        res.setSuggestedCategoryId(matched.getId());
                        res.setSuggestedCategoryName(matched.getName());
                    }
                    String priText = parsed.path("priority").asText("").toUpperCase();
                    try {
                        res.setSuggestedPriority(TicketPriority.valueOf(priText));
                    } catch (IllegalArgumentException ignored) {
                        // keep heuristic priority if LLM returned unrecognized enum
                    }
                    String llmSummary = parsed.path("summary").asText("");
                    if (StringUtils.hasText(llmSummary)) {
                        res.setSummary(llmSummary.trim());
                    }
                    res.setConfidence(0.92);
                    res.setAiGenerated(true);
                    return res;
                }
            }
            logger.warn("Gemini API returned status {}; falling back to local heuristic classifier", httpResponse.statusCode());
        } catch (Exception e) {
            logger.warn("External AI call failed, gracefully falling back to local heuristic classification: {}", e.getMessage());
        }
        return executeLocalRuleBasedAnalysis(title, description, text);
    }

    private boolean containsAny(String text, String... keywords) {
        for (String kw : keywords) {
            if (text.contains(kw)) return true;
        }
        return false;
    }

    private Category findCategoryLike(List<Category> categories, String... names) {
        for (Category c : categories) {
            for (String n : names) {
                if (StringUtils.hasText(n) && c.getName().toLowerCase().contains(n.toLowerCase())) {
                    return c;
                }
            }
        }
        return null;
    }

    private String generateIntelligentSummary(String title, String description) {
        if (!StringUtils.hasText(description)) return title;
        String clean = description.replaceAll("\\s+", " ").trim();
        if (clean.length() <= 120) return clean;
        return clean.substring(0, 117) + "...";
    }

    private String extractKeywords(String text) {
        List<String> importantWords = new ArrayList<>();
        String[] tokens = text.split("[^a-zA-Z0-9]+");
        for (String token : tokens) {
            if (token.length() > 3 && !Set.of("this", "that", "with", "from", "have", "been", "reporting", "issue", "problem").contains(token)) {
                importantWords.add(token);
                if (importantWords.size() >= 3) break;
            }
        }
        return String.join(" ", importantWords);
    }
}
