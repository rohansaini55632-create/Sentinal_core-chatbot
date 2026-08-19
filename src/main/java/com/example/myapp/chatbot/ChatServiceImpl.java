package com.example.myapp.chatbot;

import com.example.myapp.repository.AlertRepository;
import com.example.myapp.repository.AssetRepository;
import com.example.myapp.repository.AssetVulnerabilityRepository;
import com.example.myapp.repository.CveRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Locale;

@Service
public class ChatServiceImpl implements ChatService {

    @Autowired
    private AssetRepository assetRepository;

    @Autowired
    private AlertRepository alertRepository;

    @Autowired
    private AssetVulnerabilityRepository assetVulnerabilityRepository;

    @Autowired
    private CveRepository cveRepository;

    @Value("${gemini.api.key:}")
    private String geminiApiKey;

    @Override
    public ChatResponse getReply(String userMessage) {
        if (userMessage == null || userMessage.trim().isEmpty()) {
            return new ChatResponse("Hello! I am Sentinel AI, your virtual security analyst. How can I help you secure your network today?");
        }

        // Gather live database metrics to provide real-time context
        long totalAssets = assetRepository.count();
        long onlineAssets = assetRepository.countOnlineAssets();
        long offlineAssets = assetRepository.countOfflineAssets();

        long totalAlerts = alertRepository.count();
        long criticalAlerts = alertRepository.countBySeverity("CRITICAL");
        long highAlerts = alertRepository.countBySeverity("HIGH");
        long mediumAlerts = alertRepository.countBySeverity("MEDIUM");
        long lowAlerts = alertRepository.countBySeverity("LOW");

        long totalCves = cveRepository.count();
        long vulnerableInstances = assetVulnerabilityRepository.count();

        // Check if Gemini API key is configured
        String apiKey = System.getenv("GEMINI_API_KEY");
        if (apiKey == null || apiKey.trim().isEmpty()) {
            apiKey = this.geminiApiKey;
        }

        if (apiKey != null && !apiKey.trim().isEmpty()) {
            // Context-Aware LLM Mode
            return getAiReply(userMessage, apiKey, totalAssets, onlineAssets, offlineAssets,
                    totalAlerts, criticalAlerts, highAlerts, mediumAlerts, lowAlerts, totalCves, vulnerableInstances);
        } else {
            // Local Intelligent Mode (Rules engine fallback)
            return getLocalRuleReply(userMessage, totalAssets, onlineAssets, offlineAssets,
                    totalAlerts, criticalAlerts, highAlerts, mediumAlerts, lowAlerts, totalCves, vulnerableInstances);
        }
    }

    private ChatResponse getAiReply(String query, String apiKey, long totalAssets, long onlineAssets, long offlineAssets,
                                    long totalAlerts, long criticalAlerts, long highAlerts, long mediumAlerts, long lowAlerts,
                                    long totalCves, long vulnerableInstances) {
        try {
            String systemContext = String.format(
                    "You are Sentinel AI, an expert cybersecurity assistant and automated security analyst for the Sentinelcore platform. " +
                    "Your role is to help users manage their network, troubleshoot vulnerabilities, audit logs, and triage security incidents in a friendly, supportive, and professional manner.\n\n" +
                    "Here is the LIVE context of the current dashboard from the database:\n" +
                    "- **Assets/Devices**: Total: %d, Online: %d, Offline: %d\n" +
                    "- **Security Alerts**: Total: %d (Critical: %d, High: %d, Medium: %d, Low: %d)\n" +
                    "- **Vulnerabilities**: Total registered CVEs: %d, Total instances detected on host assets: %d\n\n" +
                    "When answering, be conversational, precise, and use Markdown tables or bullet points where appropriate to display list data. " +
                    "If the user asks questions about their devices, alerts, or general state, refer to the live metrics above.",
                    totalAssets, onlineAssets, offlineAssets, totalAlerts, criticalAlerts, highAlerts, mediumAlerts, lowAlerts, totalCves, vulnerableInstances
            );

            String fullPrompt = systemContext + "\n\nUser Query: " + query + "\n\nSentinel AI response:";

            // Simple manual JSON escaping
            String escapedPrompt = fullPrompt.replace("\\", "\\\\")
                    .replace("\"", "\\\"")
                    .replace("\n", "\\n")
                    .replace("\r", "\\r")
                    .replace("\t", "\\t");

            String requestBody = "{\"contents\":[{\"parts\":[{\"text\":\"" + escapedPrompt + "\"}]}]}";
            String url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" + apiKey;

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                String body = response.body();
                // Extract "text" from response
                int candidatesIdx = body.indexOf("\"candidates\"");
                if (candidatesIdx != -1) {
                    int textIdx = body.indexOf("\"text\"", candidatesIdx);
                    if (textIdx != -1) {
                        int firstQuote = body.indexOf("\"", textIdx + 6);
                        if (firstQuote != -1) {
                            int secondQuote = body.indexOf("\"", firstQuote + 1);
                            while (secondQuote != -1 && body.charAt(secondQuote - 1) == '\\') {
                                secondQuote = body.indexOf("\"", secondQuote + 1);
                            }
                            if (secondQuote != -1) {
                                String result = body.substring(firstQuote + 1, secondQuote);
                                // Unescape simple sequences
                                result = result.replace("\\n", "\n")
                                        .replace("\\r", "\r")
                                        .replace("\\t", "\t")
                                        .replace("\\\"", "\"")
                                        .replace("\\\\", "\\");
                                return new ChatResponse(result);
                            }
                        }
                    }
                }
                return new ChatResponse("I parsed the response from the AI backend but could not extract the text content. How else can I assist you?");
            } else {
                return new ChatResponse("I tried contacting my advanced cognitive processor, but it returned an HTTP " + response.statusCode() + " error. Falling back to platform summary: \n\n" +
                        getLocalRuleReply(query, totalAssets, onlineAssets, offlineAssets, totalAlerts, criticalAlerts, highAlerts, mediumAlerts, lowAlerts, totalCves, vulnerableInstances).getReply());
            }
        } catch (Exception e) {
            return new ChatResponse("There was an issue processing your query through the AI backend: " + e.getMessage() + ". Here is a local platform summary:\n\n" +
                    getLocalRuleReply(query, totalAssets, onlineAssets, offlineAssets, totalAlerts, criticalAlerts, highAlerts, mediumAlerts, lowAlerts, totalCves, vulnerableInstances).getReply());
        }
    }

    private ChatResponse getLocalRuleReply(String query, long totalAssets, long onlineAssets, long offlineAssets,
                                           long totalAlerts, long criticalAlerts, long highAlerts, long mediumAlerts, long lowAlerts,
                                           long totalCves, long vulnerableInstances) {
        String msg = query.toLowerCase(Locale.ROOT);

        if (msg.contains("hello") || msg.contains("hi") || msg.contains("hey")) {
            return new ChatResponse("Hello there! I am **Sentinel AI**, your local cybersecurity guide. I have access to real-time telemetry from your database. You can ask me about **assets/devices**, **alerts**, or **vulnerabilities**.");
        }

        if (msg.contains("device") || msg.contains("asset") || msg.contains("host") || msg.contains("online") || msg.contains("offline")) {
            return new ChatResponse(String.format(
                    "### 🖥️ Asset Intelligence Report\n\n" +
                    "We are currently tracking **%d total assets** in the system repository:\n" +
                    "- **🟢 Online Devices:** %d\n" +
                    "- **🔴 Offline/Disconnected:** %d\n\n" +
                    "To manage or investigate these nodes in detail, navigate to the **Asset Inventory** tab in your dashboard sidebar.",
                    totalAssets, onlineAssets, offlineAssets
            ));
        }

        if (msg.contains("alert") || msg.contains("critical") || msg.contains("high") || msg.contains("warning") || msg.contains("incident")) {
            String alertBreakdown = String.format(
                    "### 🚨 Active Alerts Summary\n\n" +
                    "There are **%d active alerts** requiring your attention:\n" +
                    "- **🔴 Critical:** %d\n" +
                    "- **🟠 High:** %d\n" +
                    "- **🟡 Medium:** %d\n" +
                    "- **🔵 Low:** %d\n\n" +
                    "Critical and High alerts should be investigated immediately. You can review the full audit trail and trigger remediation scripts in the **Alert Triage** and **Incident Response** sections.",
                    totalAlerts, criticalAlerts, highAlerts, mediumAlerts, lowAlerts
            );
            return new ChatResponse(alertBreakdown);
        }

        if (msg.contains("vulnerabilit") || msg.contains("cve") || msg.contains("patch") || msg.contains("scan")) {
            return new ChatResponse(String.format(
                    "### 🛡️ Vulnerability Management Summary\n\n" +
                    "Our scanners have identified **%d unique CVEs** in the catalog.\n" +
                    "There are currently **%d active vulnerable software instances** across all monitored hosts.\n\n" +
                    "**Remediation Suggestion:**\n" +
                    "1. Head to the **Vulnerability Assessment** tab.\n" +
                    "2. Trigger a fresh network scan or select a vulnerability to apply official patches automatically via our deployment agent.",
                    totalCves, vulnerableInstances
            ));
        }

        if (msg.contains("help") || msg.contains("what can you do") || msg.contains("features")) {
            return new ChatResponse(
                    "### 💡 Sentinel AI - Capabilities & Command Reference\n\n" +
                    "I can help you monitor and secure your infrastructure! Try asking:\n" +
                    "- *\"How many assets are currently online?\"*\n" +
                    "- *\"Give me a summary of critical alerts\"*\n" +
                    "- *\"What is the vulnerability status of the system?\"*\n\n" +
                    "> **Tip:** To enable full-scale conversational AI queries, set the `GEMINI_API_KEY` environment variable on the server."
            );
        }

        // Default local response
        return new ChatResponse(String.format(
                "### 🛰️ Sentinelcore Dashboard Status\n\n" +
                "I am here to assist! Since `GEMINI_API_KEY` is not currently set, I am running in local mode. Here is a quick snapshot of the system:\n\n" +
                "- **Devices:** %d monitored (%d online)\n" +
                "- **Alerts:** %d active warnings (%d Critical)\n" +
                "- **Vulnerabilities:** %d detected issues\n\n" +
                "Ask me about any of these areas or add an API key for conversational intelligence!",
                totalAssets, onlineAssets, totalAlerts, criticalAlerts, vulnerableInstances
        ));
    }
}
