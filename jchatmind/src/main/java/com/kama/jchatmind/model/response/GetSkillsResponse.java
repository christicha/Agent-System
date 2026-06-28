package com.kama.jchatmind.model.response;

import com.kama.jchatmind.model.vo.SkillVO;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class GetSkillsResponse {
    private SkillVO[] skills;
}
