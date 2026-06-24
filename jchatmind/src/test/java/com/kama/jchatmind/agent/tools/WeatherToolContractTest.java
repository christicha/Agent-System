package com.kama.jchatmind.agent.tools;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.method.MethodToolCallbackProvider;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class WeatherToolContractTest {

    @Test
    void exposesAdcodeAndWeatherAsSeparateTools() {
        ToolCallback[] callbacks = MethodToolCallbackProvider.builder()
                .toolObjects(new AdcodeTool(), new WeatherTool())
                .build()
                .getToolCallbacks();

        Set<String> names = Arrays.stream(callbacks)
                .map(callback -> callback.getToolDefinition().name())
                .collect(Collectors.toSet());

        assertEquals(Set.of("resolve_adcode", "weather"), names);
    }

    @Test
    void weatherRejectsLocationNameAndRequestsAdcodeResolution() {
        ToolResult<String> result = new WeatherTool().getWeather("\u5357\u4eac", null);

        assertFalse(result.isSuccess());
        assertTrue(result.isRetryable());
        assertTrue(result.getLlmAdvice().contains("resolve_adcode"));
    }

    @Test
    void adcodeToolIsAlwaysAvailableWhileWeatherRemainsSelectable() {
        assertEquals(ToolType.FIXED, new AdcodeTool().getType());
        assertEquals(ToolType.OPTIONAL, new WeatherTool().getType());
    }

    @Test
    void resolvesLianyungangFromSingleDistrictResultWithoutGeocodeFallback() {
        AdcodeTool tool = new AdcodeTool();
        ReflectionTestUtils.setField(tool, "amapKey", "test-key");
        ReflectionTestUtils.setField(
                tool,
                "districtUrl",
                "https://restapi.amap.com/v3/config/district"
        );

        RestTemplate restTemplate = (RestTemplate) ReflectionTestUtils.getField(tool, "restTemplate");
        MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();
        server.expect(requestTo(
                        "https://restapi.amap.com/v3/config/district"
                                + "?keywords=%E8%BF%9E%E4%BA%91%E6%B8%AF"
                                + "&subdistrict=3&extensions=base&output=JSON&key=test-key"
                ))
                .andRespond(withSuccess(
                        """
                        {
                          "status": "1",
                          "info": "OK",
                          "infocode": "10000",
                          "count": "1",
                          "districts": [{
                            "citycode": "0518",
                            "adcode": "320700",
                            "name": "\u8fde\u4e91\u6e2f\u5e02",
                            "level": "city",
                            "districts": []
                          }]
                        }
                        """,
                        MediaType.APPLICATION_JSON
                ));

        ToolResult<AdcodeTool.AdcodeResult> result = tool.resolveAdcode("\u8fde\u4e91\u6e2f");

        assertTrue(result.isSuccess());
        assertEquals("320700", result.getResult().adcode());
        assertEquals("\u8fde\u4e91\u6e2f\u5e02", result.getResult().name());
        server.verify();
    }
}
