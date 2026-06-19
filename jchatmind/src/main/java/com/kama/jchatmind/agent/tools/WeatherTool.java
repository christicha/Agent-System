package com.kama.jchatmind.agent.tools;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

@Component
public class WeatherTool implements Tool {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${amap.weather.key:}")
    private String amapKey;

    @Value("${amap.weather.weather-url:https://restapi.amap.com/v3/weather/weatherInfo}")
    private String weatherUrl;

    @Value("${amap.weather.extensions:base}")
    private String extensions;

    @Override
    public String getName() {
        return "weatherTool";
    }

    @Override
    public String getDescription() {
        return "Query Amap weather by adcode. Call resolve_adcode before this tool for every new location.";
    }

    @Override
    public ToolType getType() {
        return ToolType.OPTIONAL;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Require a six-digit adcode, then validate Amap weather JSON and weather value ranges.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "weather",
            description = "Query weather using a six-digit Amap adcode. Never pass a city name. For every new location, first call resolve_adcode(location), then pass its returned adcode here."
    )
    public ToolResult<String> getWeather(String adcode, String date) {
        if (!StringUtils.hasText(adcode) || !adcode.matches("\\d{6}")) {
            return ToolResult.failure(
                    "Weather requires a six-digit Amap adcode, but received: " + adcode,
                    true,
                    "Call resolve_adcode with the user's location first, then retry weather with the returned six-digit adcode."
            );
        }
        if (!StringUtils.hasText(amapKey)) {
            return ToolResult.failure(
                    "Amap weather key is not configured",
                    false,
                    "Configure amap.weather.key in application.yaml."
            );
        }

        try {
            Map<String, Object> weatherResponse = queryWeather(adcode);
            ToolResult<String> validated = validateFeedback(
                    ToolResult.success(objectMapper.writeValueAsString(weatherResponse))
            );
            if (validated.isSuccess()) {
                validated.setValidationMessage(
                        "Weather query used adcode=" + adcode + "; " + validated.getValidationMessage()
                );
            }
            return validated;
        } catch (Exception e) {
            return ToolResult.failure(
                    "Weather query failed for adcode " + adcode + ": " + e.getMessage(),
                    true,
                    "Keep the resolved adcode and retry weather once. Do not replace it with a city name."
            );
        }
    }

    private Map<String, Object> queryWeather(String adcode) throws JsonProcessingException {
        URI uri = UriComponentsBuilder.fromHttpUrl(weatherUrl)
                .queryParam("city", adcode)
                .queryParam("extensions", extensions)
                .queryParam("output", "JSON")
                .queryParam("key", amapKey)
                .build()
                .encode()
                .toUri();

        try {
            byte[] body = restTemplate.getForObject(uri, byte[].class);
            if (body == null || body.length == 0) {
                throw new IllegalStateException("Amap response body is empty");
            }
            String json = new String(body, StandardCharsets.UTF_8);
            Map<String, Object> response = objectMapper.readValue(json, new TypeReference<>() {
            });
            ensureAmapSuccess(response, "weather");
            return response;
        } catch (RestClientException e) {
            throw new IllegalStateException("Amap HTTP request failed: " + e.getMessage(), e);
        }
    }

    @Override
    public <T> ToolResult<T> validateFeedback(ToolResult<T> result) {
        result = Tool.super.validateFeedback(result);
        if (!result.isSuccess() || !(result.getResult() instanceof String json)) {
            return result;
        }
        try {
            Map<String, Object> parsed = objectMapper.readValue(json, new TypeReference<>() {
            });
            ensureAmapSuccess(parsed, "weather");
            if ("all".equalsIgnoreCase(extensions)) {
                validateForecasts(parsed);
            } else {
                validateLives(parsed);
            }
            result.setValidationMessage("Weather JSON parsed and weather values are reasonable.");
            return result;
        } catch (Exception e) {
            return validationFailure(
                    "Weather result validation failed: " + e.getMessage(),
                    true,
                    "Retry weather with the same resolved adcode and verify Amap returned valid weather data."
            );
        }
    }

    private void validateLives(Map<String, Object> parsed) {
        List<Map<String, Object>> lives = asListOfMap(parsed.get("lives"));
        if (lives.isEmpty()) {
            throw new IllegalStateException("Weather response has no lives data");
        }
        Map<String, Object> live = lives.get(0);
        validateTemperature(live.get("temperature"), "temperature");
        validateHumidity(live.get("humidity"));
        requireText(live, "weather");
        requireText(live, "adcode");
    }

    private void validateForecasts(Map<String, Object> parsed) {
        List<Map<String, Object>> forecasts = asListOfMap(parsed.get("forecasts"));
        if (forecasts.isEmpty()) {
            throw new IllegalStateException("Weather response has no forecasts data");
        }
        List<Map<String, Object>> casts = asListOfMap(forecasts.get(0).get("casts"));
        if (casts.isEmpty()) {
            throw new IllegalStateException("Weather forecast response has no casts data");
        }
        Map<String, Object> cast = casts.get(0);
        validateTemperature(cast.get("daytemp"), "daytemp");
        validateTemperature(cast.get("nighttemp"), "nighttemp");
        requireText(cast, "dayweather");
        requireText(cast, "nightweather");
    }

    private void ensureAmapSuccess(Map<String, Object> response, String apiName) {
        if (!"1".equals(String.valueOf(response.get("status")))) {
            throw new IllegalStateException("Amap " + apiName + " API failed: info="
                    + response.get("info") + ", infocode=" + response.get("infocode"));
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> asListOfMap(Object value) {
        if (value instanceof List<?> list) {
            return list.stream()
                    .filter(item -> item instanceof Map<?, ?>)
                    .map(item -> (Map<String, Object>) item)
                    .toList();
        }
        return List.of();
    }

    private void validateTemperature(Object value, String fieldName) {
        double temperature = parseDouble(value, fieldName);
        if (temperature < -90 || temperature > 60) {
            throw new IllegalStateException(fieldName + " is outside a reasonable range: " + temperature);
        }
    }

    private void validateHumidity(Object value) {
        double humidity = parseDouble(value, "humidity");
        if (humidity < 0 || humidity > 100) {
            throw new IllegalStateException("humidity is outside 0-100%: " + humidity);
        }
    }

    private double parseDouble(Object value, String fieldName) {
        if (value == null || !StringUtils.hasText(value.toString())) {
            throw new IllegalStateException(fieldName + " is empty");
        }
        return Double.parseDouble(value.toString());
    }

    private void requireText(Map<String, Object> data, String fieldName) {
        Object value = data.get(fieldName);
        if (value == null || !StringUtils.hasText(value.toString())) {
            throw new IllegalStateException(fieldName + " is empty");
        }
    }
}
