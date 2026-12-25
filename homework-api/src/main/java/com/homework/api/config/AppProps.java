package com.homework.api.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class AppProps {
    @Value("${homework.data-dir:./data}") public String dataDir;
    @Value("${homework.admin-password:}") public String adminPassword;
    @Value("${homework.static-dir:}") public String staticDir;
    @Value("${homework.font-path:/usr/share/fonts/truetype/lxgw-wenkai/LXGWWenKai-Regular.ttf}") public String fontPath;
    @Value("${homework.file-secret:}") public String fileSecret;
    @Value("${homework.daily-pages:30}") public int dailyPages;
    @Value("${homework.worker-threads:3}") public int workerThreads;
    @Value("${homework.image-keep-days:180}") public int imageKeepDays;

    @Value("${homework.ai.base-url:}") public String aiBaseUrl;
    @Value("${homework.ai.api-key:}") public String aiApiKey;
    @Value("${homework.ai.vision-model:}") public String visionModel;
    /** 评测过的模型名（一部分即可，多个用逗号隔开）。应答的不在其中就当失败；留空不查。 */
    @Value("${homework.ai.expect-model:}") public String expectModel;
    @Value("${homework.ai.text-model:}") public String textModel;
    /** 供应商自己的参数（JSON），原样并进请求体，如千问的 {"enable_thinking":false}；留空不加 */
    @Value("${homework.ai.extra-body:}") public String aiExtraBody;
    /** 快批时另加的参数（JSON），如 {"enable_thinking":false}。填了就分两遍批：先快批给家长看，再细看一遍补漏；留空只批一遍 */
    @Value("${homework.ai.fast-body:}") public String aiFastBody;
    /** 模型线路出问题时，隔多久再试（秒），试完为止 */
    @Value("${homework.ai.retry-seconds:4,15,30,60}") public int[] retrySeconds;
    @Value("${homework.ai.max-concurrent:10}") public int aiMaxConcurrent;
    @Value("${homework.ai.provider-name:}") public String providerName;

    @Value("${homework.wechat.app-id:}") public String wechatAppId;
    @Value("${homework.wechat.app-secret:}") public String wechatAppSecret;
    @Value("${homework.wechat.trial-key:}") public String wechatTrialKey;

    public boolean aiConfigured() { return !blank(aiApiKey) && !blank(aiBaseUrl) && !blank(visionModel); }
    public boolean wechatConfigured() { return !blank(wechatAppId) && !blank(wechatAppSecret); }
    /** 没单独配文本模型时，出练习题也用视觉模型。 */
    public String textModel() { return blank(textModel) ? visionModel : textModel; }
    private static boolean blank(String s) { return s == null || s.isBlank(); }
}
