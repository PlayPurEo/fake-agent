package com.fakeagent.model.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 用例评审与补充用例共用的入参对象。
 *
 * <p>用例评审使用 caseContent（必需）和 requirementContent（可选）；
 * 补充用例使用 reviewResult（必需）。
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class CaseTaskRequest implements Serializable {

    private static final long serialVersionUID = 1L;

    /** 用例内容，评审接口必需 */
    private String caseContent;

    /** 参考需求，评审接口可选；未提供时填空字符串 */
    private String requirementContent;

    /** 评审结果，补充用例接口必需 */
    private String reviewResult;
}
