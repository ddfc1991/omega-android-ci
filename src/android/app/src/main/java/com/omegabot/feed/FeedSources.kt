package com.omegabot.feed

/**
 * [omegabot 1.0.10] Built-in RSS / Atom sources. Each has fallback URLs tried in order.
 * Every primary URL answered 200 with items from a non-browser UA on 2026-12-06.
 * Disabled ones are offered in 来源 and can be switched on.
 */
object FeedSources {
    data class Seed(val id: String, val name: String, val urls: List<String>, val tags: List<String>, val enabled: Boolean = true)

    val seeds: List<Seed> = listOf(
        // 中文 · 科技 / AI
        Seed("ithome", "IT之家", listOf("https://www.ithome.com/rss/"), listOf("数码", "手机")),
        Seed("sspai", "少数派", listOf("https://sspai.com/feed"), listOf("效率", "数码")),
        Seed("ifanr", "爱范儿", listOf("https://www.ifanr.com/feed"), listOf("数码", "互联网")),
        Seed("36kr", "36氪快讯", listOf("https://www.36kr.com/feed-newsflash", "https://36kr.com/feed-newsflash"), listOf("商业", "互联网")),
        Seed("cnbeta", "cnBeta", listOf("https://www.cnbeta.com.tw/backend.php"), listOf("数码", "互联网")),
        Seed("solidot", "Solidot", listOf("https://www.solidot.org/index.rss"), listOf("科学", "编程")),
        Seed("leiphone", "雷峰网", listOf("https://www.leiphone.com/feed"), listOf("AI", "芯片")),
        Seed("landian", "蓝点网", listOf("https://www.landiannews.com/feed"), listOf("互联网", "安全")),
        Seed("tmtpost", "钛媒体", listOf("https://www.tmtpost.com/rss.xml"), listOf("商业", "互联网")),
        Seed("v2ex", "V2EX", listOf("https://www.v2ex.com/index.xml"), listOf("编程"), enabled = false),
        Seed("ruanyf", "阮一峰的网络日志", listOf("https://www.ruanyifeng.com/blog/atom.xml", "https://feeds.feedburner.com/ruanyifeng"), listOf("编程")),
        Seed("appinn", "小众软件", listOf("https://www.appinn.com/feed/"), listOf("效率"), enabled = false),
        // 中文 · 新闻
        Seed("chinanews", "中国新闻网", listOf("https://www.chinanews.com.cn/rss/scroll-news.xml"), listOf("社会", "国际")),
        Seed("bbczh", "BBC 中文", listOf("https://feeds.bbci.co.uk/zhongwen/simp/rss.xml"), listOf("国际")),
        // English · tech / AI
        Seed("hn", "Hacker News", listOf("https://hnrss.org/frontpage", "https://news.ycombinator.com/rss"), listOf("编程")),
        Seed("verge", "The Verge", listOf("https://www.theverge.com/rss/index.xml"), listOf("数码"), enabled = false),
        Seed("ars", "Ars Technica", listOf("https://arstechnica.com/feed/"), listOf("科学", "数码"), enabled = false),
        Seed("mittr", "MIT Technology Review", listOf("https://www.technologyreview.com/feed/"), listOf("AI", "科学")),
        Seed("hf", "Hugging Face Blog", listOf("https://huggingface.co/blog/feed.xml"), listOf("AI")),
        Seed("openai", "OpenAI News", listOf("https://openai.com/news/rss.xml"), listOf("AI"), enabled = false),
        Seed("ghblog", "GitHub Blog", listOf("https://github.blog/feed/"), listOf("编程"), enabled = false),
    )

    fun entities(): List<FeedSourceEntity> = seeds.map {
        FeedSourceEntity(it.id, it.name, it.urls.joinToString("\n"), it.enabled, true, it.tags.joinToString(","))
    }

    /**
     * Keyword tagger vocabulary: tag → keywords (case-insensitive for Latin). Used for items and for
     * reading interests out of the user's chats and memory.
     */
    val vocab: Map<String, List<String>> = linkedMapOf(
        "AI" to listOf("ai", "人工智能", "大模型", "llm", "gpt", "openai", "claude", "gemini", "deepseek", "智能体", "agent", "机器学习", "神经网络", "生成式", "aigc", "copilot", "qwen", "通义", "文心", "豆包", "kimi", "chatgpt", "多模态", "推理模型", "token"),
        "编程" to listOf("编程", "代码", "程序员", "开发者", "github", "开源", "python", "rust", "kotlin", "java", "javascript", "typescript", "sdk", "编译", "linux", "docker", "数据库", "前端", "后端", "框架", "api"),
        "手机" to listOf("手机", "iphone", "安卓", "android", "小米", "华为", "oppo", "vivo", "荣耀", "三星", "pixel", "一加", "realme", "鸿蒙", "harmonyos", "ios", "骁龙", "天玑", "折叠屏"),
        "芯片" to listOf("芯片", "半导体", "英伟达", "nvidia", "amd", "intel", "英特尔", "台积电", "gpu", "cpu", "处理器", "光刻", "晶圆"),
        "互联网" to listOf("互联网", "腾讯", "阿里", "字节", "百度", "京东", "美团", "拼多多", "抖音", "微信", "小红书", "快手", "b站", "电商"),
        "汽车" to listOf("汽车", "电动车", "新能源", "特斯拉", "tesla", "比亚迪", "蔚来", "小鹏", "理想汽车", "智驾", "自动驾驶", "问界", "小米汽车", "su7", "车型"),
        "数码" to listOf("电脑", "笔记本", "平板", "ipad", "mac", "耳机", "相机", "显示器", "键盘", "手表", "评测", "上手", "苹果", "apple"),
        "游戏" to listOf("游戏", "steam", "任天堂", "switch", "playstation", "xbox", "原神", "米哈游", "电竞", "黑神话", "主机"),
        "科学" to listOf("科学", "物理", "天文", "宇宙", "太空", "spacex", "nasa", "航天", "火箭", "量子", "生物", "基因", "医学", "科学家"),
        "商业" to listOf("融资", "财报", "营收", "上市", "ipo", "投资", "估值", "收购", "裁员", "ceo", "股价", "创业"),
        "财经" to listOf("经济", "股市", "a股", "美股", "央行", "利率", "通胀", "gdp", "人民币", "美元", "关税", "降息"),
        "安全" to listOf("安全", "漏洞", "黑客", "攻击", "隐私", "加密", "泄露", "病毒", "勒索", "cve"),
        "国际" to listOf("美国", "欧洲", "日本", "俄罗斯", "乌克兰", "以色列", "联合国", "特朗普", "外交", "欧盟", "白宫"),
        "社会" to listOf("教育", "高考", "医疗", "就业", "住房", "警方", "法院", "事故", "民生"),
        "效率" to listOf("效率", "工具", "app", "软件", "插件", "浏览器", "笔记", "工作流", "自动化"),
    )
}
