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
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class AdcodeTool implements Tool {

    private static final String CITY_SUFFIX = "\u5e02";
    private static final String DISTRICT_SUFFIX = "\u533a";
    private static final String COUNTY_SUFFIX = "\u53bf";
    private static final String AUTONOMOUS_COUNTY_SUFFIX = "\u81ea\u6cbb\u53bf";
    private static final String BANNER_SUFFIX = "\u65d7";

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${amap.weather.key:}")
    private String amapKey;

    @Value("${amap.weather.district-url:https://restapi.amap.com/v3/config/district}")
    private String districtUrl;

    @Value("${amap.weather.geocode-url:https://restapi.amap.com/v3/geocode/geo}")
    private String geocodeUrl;

    @Override
    public String getName() {
        return "adcodeTool";
    }

    @Override
    public String getDescription() {
        return "Resolve a Chinese location name to an Amap adcode. This must be called before the weather tool.";
    }

    @Override
    public ToolType getType() {
        return ToolType.FIXED;
    }

    @Override
    public String getFeedbackValidationStrategy() {
        return "Validate that Amap returned an exact administrative location and a six-digit adcode.";
    }

    @org.springframework.ai.tool.annotation.Tool(
            name = "resolve_adcode",
            description = "Required first step for weather queries. Resolve a Chinese city, district, county, banner, or composite administrative location name to an Amap six-digit adcode. Pass the returned adcode to the weather tool."
    )
    public ToolResult<AdcodeResult> resolveAdcode(String location) {
        if (!StringUtils.hasText(location)) {
            return ToolResult.failure(
                    "Location cannot be empty",
                    true,
                    "Ask the user which city, district, or county should be resolved."
            );
        }
        if (!StringUtils.hasText(amapKey)) {
            return ToolResult.failure(
                    "Amap key is not configured",
                    false,
                    "Configure amap.weather.key in application.yaml."
            );
        }

        try {
            ResolvedDistrict district = resolveDistrict(location);
            return validateFeedback(ToolResult.success(new AdcodeResult(
                    district.name(),
                    district.adcode(),
                    district.level()
            )));
        } catch (LocationResolutionException e) {
            return ToolResult.failure(
                    "Unable to resolve location with Amap: " + location,
                    false,
                    "Ask the user for a complete administrative location, preferably province plus city or district."
            );
        } catch (Exception e) {
            return ToolResult.failure(
                    "Adcode query failed: " + e.getMessage(),
                    true,
                    "Retry resolve_adcode once with a more complete location name."
            );
        }
    }

    @Override
    public <T> ToolResult<T> validateFeedback(ToolResult<T> result) {
        result = Tool.super.validateFeedback(result);
        if (!result.isSuccess() || !(result.getResult() instanceof AdcodeResult adcodeResult)) {
            return result;
        }
        if (!StringUtils.hasText(adcodeResult.name())
                || !StringUtils.hasText(adcodeResult.adcode())
                || !adcodeResult.adcode().matches("\\d{6}")) {
            return validationFailure(
                    "Amap returned an invalid administrative location or adcode",
                    true,
                    "Call resolve_adcode again with a more complete administrative location."
            );
        }
        result.setValidationMessage(
                "Resolved " + adcodeResult.name() + " to adcode " + adcodeResult.adcode()
                        + ". The next tool call must be weather(adcode=\"" + adcodeResult.adcode() + "\")."
        );
        return result;
    }

    private ResolvedDistrict resolveDistrict(String location) throws JsonProcessingException {
        String normalizedInput = normalizeLocation(location);
        Set<String> candidates = buildCandidates(normalizedInput);
        ResolvedDistrict bestMatch = null;
        int bestScore = Integer.MIN_VALUE;

        for (String candidate : candidates) {
            Map<String, Object> response = queryDistrict(candidate);
            List<Map<String, Object>> roots = asListOfMap(response.get("districts"));
            ResolvedDistrict singleMatch = singleValidDistrict(roots);
            if (singleMatch != null) {
                return singleMatch;
            }

            List<Map<String, Object>> allDistricts = new ArrayList<>();
            flattenDistricts(roots, allDistricts);
            for (Map<String, Object> district : allDistricts) {
                String name = text(district.get("name"));
                String adcode = text(district.get("adcode"));
                String level = text(district.get("level"));
                if (!StringUtils.hasText(name) || !adcode.matches("\\d{6}")) {
                    continue;
                }
                int score = matchScore(normalizedInput, candidate, name, level);
                if (score > bestScore) {
                    bestScore = score;
                    bestMatch = new ResolvedDistrict(name, adcode, level);
                }
            }
            if (bestScore >= 1000) {
                break;
            }
        }

        if (bestMatch == null || bestScore < 100) {
            ResolvedDistrict geocoded = resolveByGeocoding(normalizedInput, candidates);
            if (geocoded != null) {
                return geocoded;
            }
            throw new LocationResolutionException();
        }
        return bestMatch;
    }

    private ResolvedDistrict resolveByGeocoding(String input, Set<String> candidates)
            throws JsonProcessingException {
        ResolvedDistrict bestMatch = null;
        int bestScore = Integer.MIN_VALUE;
        for (String candidate : candidates) {
            URI uri = UriComponentsBuilder.fromHttpUrl(geocodeUrl)
                    .queryParam("address", candidate)
                    .queryParam("output", "JSON")
                    .queryParam("key", amapKey)
                    .build()
                    .encode()
                    .toUri();
            Map<String, Object> response;
            try {
                response = requestJson(uri);
                ensureAmapSuccess(response, "geocode");
            } catch (Exception ignored) {
                continue;
            }

            for (Map<String, Object> geocode : asListOfMap(response.get("geocodes"))) {
                String adcode = text(geocode.get("adcode"));
                if (!adcode.matches("\\d{6}")) {
                    continue;
                }
                String formattedAddress = text(geocode.get("formatted_address"));
                String city = collectionText(geocode.get("city"));
                String district = collectionText(geocode.get("district"));
                String name = StringUtils.hasText(district)
                        ? district
                        : StringUtils.hasText(city) ? city : formattedAddress;
                int score = Math.max(
                        matchScore(input, candidate, name, "geocode"),
                        containsScore(formattedAddress, input, candidate)
                );
                if (score > bestScore) {
                    bestScore = score;
                    bestMatch = new ResolvedDistrict(name, adcode, "geocode");
                }
            }
        }
        return bestScore >= 100 ? bestMatch : null;
    }

    private Map<String, Object> queryDistrict(String keyword) throws JsonProcessingException {
        URI uri = UriComponentsBuilder.fromHttpUrl(districtUrl)
                .queryParam("keywords", keyword)
                .queryParam("subdistrict", 3)
                .queryParam("extensions", "base")
                .queryParam("output", "JSON")
                .queryParam("key", amapKey)
                .build()
                .encode()
                .toUri();
        Map<String, Object> response = requestJson(uri);
        ensureAmapSuccess(response, "district");
        return response;
    }

    private Map<String, Object> requestJson(URI uri) throws JsonProcessingException {
        try {
            byte[] body = restTemplate.getForObject(uri, byte[].class);
            if (body == null || body.length == 0) {
                throw new IllegalStateException("Amap response body is empty");
            }
            String json = new String(body, StandardCharsets.UTF_8);
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (RestClientException e) {
            throw new IllegalStateException("Amap HTTP request failed: " + e.getMessage(), e);
        }
    }

    private ResolvedDistrict singleValidDistrict(List<Map<String, Object>> roots) {
        if (roots.size() != 1) {
            return null;
        }
        Map<String, Object> district = roots.get(0);
        String name = text(district.get("name"));
        String adcode = text(district.get("adcode"));
        String level = text(district.get("level"));
        if (!StringUtils.hasText(name) || !adcode.matches("\\d{6}")) {
            return null;
        }
        return new ResolvedDistrict(name, adcode, level);
    }

    private void flattenDistricts(List<Map<String, Object>> districts, List<Map<String, Object>> output) {
        for (Map<String, Object> district : districts) {
            output.add(district);
            flattenDistricts(asListOfMap(district.get("districts")), output);
        }
    }

    private Set<String> buildCandidates(String location) {
        Set<String> candidates = new LinkedHashSet<>();
        candidates.add(location);
        String withoutSuffix = stripAdministrativeSuffix(location);
        if (!withoutSuffix.equals(location)) {
            candidates.add(withoutSuffix);
        } else {
            candidates.add(location + CITY_SUFFIX);
        }

        int citySeparator = location.lastIndexOf(CITY_SUFFIX);
        if (citySeparator >= 0 && citySeparator < location.length() - 1) {
            String parentCity = location.substring(0, citySeparator + 1);
            String child = location.substring(citySeparator + 1);
            candidates.add(child);
            candidates.add(stripAdministrativeSuffix(child));
            if (!hasAdministrativeSuffix(child)) {
                candidates.add(child + DISTRICT_SUFFIX);
                candidates.add(child + COUNTY_SUFFIX);
                candidates.add(parentCity + child + DISTRICT_SUFFIX);
                candidates.add(parentCity + child + COUNTY_SUFFIX);
            }
        }
        candidates.removeIf(candidate -> !StringUtils.hasText(candidate));
        return candidates;
    }

    private int matchScore(String input, String candidate, String districtName, String level) {
        String normalizedDistrict = normalizeLocation(districtName);
        String inputCore = stripAdministrativeSuffix(input);
        String candidateCore = stripAdministrativeSuffix(candidate);
        String districtCore = stripAdministrativeSuffix(normalizedDistrict);
        int score = 0;
        if (normalizedDistrict.equals(input)) score += 1000;
        if (normalizedDistrict.equals(candidate)) score += 900;
        if (districtCore.equals(inputCore)) score += 700;
        if (districtCore.equals(candidateCore)) score += 600;
        if (input.contains(normalizedDistrict) || normalizedDistrict.contains(input)) score += 300;
        if (inputCore.contains(districtCore) || districtCore.contains(inputCore)) score += 200;
        if ("city".equalsIgnoreCase(level) || "district".equalsIgnoreCase(level)) score += 20;
        return score;
    }

    private int containsScore(String formattedAddress, String input, String candidate) {
        if (!StringUtils.hasText(formattedAddress)) return 0;
        if (formattedAddress.contains(input)) return 500;
        if (formattedAddress.contains(candidate)) return 400;
        return formattedAddress.contains(stripAdministrativeSuffix(input)) ? 300 : 0;
    }

    private String normalizeLocation(String value) {
        return value == null ? "" : value.replaceAll("\\s+", "").trim();
    }

    private boolean hasAdministrativeSuffix(String value) {
        return value.endsWith(CITY_SUFFIX)
                || value.endsWith(DISTRICT_SUFFIX)
                || value.endsWith(COUNTY_SUFFIX)
                || value.endsWith(AUTONOMOUS_COUNTY_SUFFIX)
                || value.endsWith(BANNER_SUFFIX);
    }

    private String stripAdministrativeSuffix(String value) {
        String[] suffixes = {
                AUTONOMOUS_COUNTY_SUFFIX, CITY_SUFFIX, DISTRICT_SUFFIX, COUNTY_SUFFIX, BANNER_SUFFIX
        };
        for (String suffix : suffixes) {
            if (value.endsWith(suffix) && value.length() > suffix.length()) {
                return value.substring(0, value.length() - suffix.length());
            }
        }
        return value;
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

    private String text(Object value) {
        return value == null ? "" : value.toString().trim();
    }

    private String collectionText(Object value) {
        if (value instanceof List<?> list) {
            return list.isEmpty() ? "" : text(list.get(0));
        }
        return text(value);
    }

    public record AdcodeResult(String name, String adcode, String level) {
    }

    private record ResolvedDistrict(String name, String adcode, String level) {
    }

    private static class LocationResolutionException extends RuntimeException {
    }
}
