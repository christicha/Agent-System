package com.kama.jchatmind.model.vo;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ChatModelVO {
    private String id;

    private String provider;

    private String model;

    private String label;
}
