package app.island.plus

/** Editorial introductions and local theme photos, never live recommendations or original covers. */
object Demo {
    // Keep the fifteen selections from library.js. Institution pages below confirm the additional social links.
    val items: List<Work> = listOf(
        Work(
            "https://www.bilibili.com/video/BV1ncLw6LEiD/",
            "徒步阿尔卑斯山，寻找光与构图", "摄影", "外拍记录",
            "跟着 Thomas Heaton 走进瑞士的山谷，看他如何一边徒步，一边选择拍摄机位。",
            "lake", demo = true
        ),
        Work(
            "https://sspai.com/post/86358",
            "从产品经理到独立开发者", "编程", "亲历故事",
            "Kenny 讲述自学编程、独立完成两款 App 的经历，以及从想法走到产品的过程。",
            "mac", demo = true
        ),
        Work(
            "https://www.youtube.com/watch?v=1oB1oDrDkHM",
            "一个人的手冲：用 V60 冲好一杯咖啡", "生活", "操作教程",
            "James Hoffmann 示范单杯冲煮的注水节奏，明早就可以用手边的器具试一试。",
            "coffee2", demo = true
        ),
        Work(
            "https://github.com/android/nowinandroid",
            "用 Kotlin 和 Compose 构建一款资讯应用", "编程", "开源示例",
            "从 Now in Android 的主题订阅入手，看一张资讯卡片如何从数据层走到屏幕。",
            "pc", demo = true
        ),
        // https://www.gxu.edu.cn/info/1004/40079.htm
        Work(
            "https://mp.weixin.qq.com/s/sYilAfmnP29AQ9Z3ZShCUg",
            "给鸟留一片落叶，广西大学的校园观察", "自然", "观察记录",
            "原生泥岸、倒木和落叶能给鸟儿带来什么？跟着师生走进试验田和小树林。",
            "forest", demo = true
        ),
        // https://msys.cdu.edu.cn/info/1045/20026.htm
        Work(
            "https://www.xiaohongshu.com/discovery/item/68c3e15a000000001b022342?type=video",
            "看一味冬虫夏草如何走进动画", "创作", "作品预告",
            "成都大学创作团队的《中药传说》首支预告片，把本草故事搬进动画世界。",
            "book", demo = true
        ),
        Work(
            "https://www.bilibili.com/video/BV1aL41187Ah/",
            "竹林听雨，留一段时间给自己", "自然", "沉浸体验",
            "没有需要记住的知识，给阅读和工作配一点自然的声音。",
            "forest", demo = true
        ),
        Work(
            "https://www.bilibili.com/video/BV19i4y1G7J6/",
            "从木料开始，亲手做一条小板凳", "手作", "操作教程",
            "小镇老金带你看清木凳的结构，适合周末动手试试。",
            "wood", demo = true
        ),
        Work(
            "https://sspai.com/post/79795",
            "风光摄影指北：在不同焦段里跋涉", "摄影", "经验分享",
            "从照片想表达的情绪谈起，再聊拍摄时的技术取舍。",
            "ice", demo = true
        ),
        Work(
            "https://www.ruanyifeng.com/blog/2015/12/git-workflow.html",
            "和别人一起写代码时，如何选择 Git 工作流？", "编程", "经验分享",
            "阮一峰用图解对照几种团队协作方式。",
            "pc", demo = true
        ),
        Work(
            "https://sspai.com/post/90963",
            "重新认识读书这件小事", "生活", "亲历故事",
            "一位读者重新整理自己的阅读习惯与心得。",
            "book", demo = true
        ),
        Work(
            "https://sspai.com/post/89929",
            "在京郊，走一段北灵山的草甸", "自然", "徒步游记",
            "一篇真实的周末徒步记录，看看北京的另一面。",
            "alps", demo = true
        ),
        Work(
            "https://github.com/prof18/RSS-Parser/releases/tag/6.2.0",
            "RSS Parser 6.2 怎样处理一条消息里的多张图？", "编程", "版本记录",
            "维护者列出了媒体字段的变化。可以对照旧版，检查自己的阅读器需要改哪些地方。",
            "desk", demo = true
        ),
        // https://sydney.china-consulate.gov.cn/whjw/zxzy/202205/t20220507_10682892.htm
        Work(
            "https://mp.weixin.qq.com/s/HfoInBfd5yYM9IWaAnX_Tw",
            "云南陶艺，建水紫陶如何落笔", "手作", "制作记录",
            "从制泥、拉坯到在湿坯上作画，看匠人如何把书画留在一件陶器上。",
            "wood", demo = true
        ),
        // https://zjcm.edu.cn/zyxw/mtjj/202507/65398.html
        Work(
            "https://www.xiaohongshu.com/explore/685517e5000000000b01ef5c?type=video",
            "杭州新开了一所音乐剧学院", "生活", "现场报道",
            "杭州城事画报记录浙江音乐学院的音乐剧学院成立，第一部筹排的作品将讲述杭州故事。",
            "city", demo = true
        ),
        Work(
            "https://sspai.com/post/74083",
            "当我在拍照时，我在思考什么？", "摄影", "经验分享",
            "重新观察人与环境的关系，找到自己按快门的理由。",
            "camera", demo = true
        ),
        Work(
            "https://www.bilibili.com/opus/455121707084189523",
            "手冲咖啡，研磨度与水温如何互相影响？", "生活", "冲煮实验",
            "一组实际冲煮对比，看看温度变化如何影响风味。",
            "coffee", demo = true
        ),
        Work(
            "https://www.youtube.com/watch?v=kAwEMHwjIck",
            "用日式榫卯做一张长凳", "手作", "制作记录",
            "从细节观察木头之间如何咬合，跟着制作过程学结构。",
            "work", demo = true
        ),
        Work(
            "https://www.bilibili.com/video/BV17MsazeEyS/",
            "周日夜晚，走进东京的街巷", "生活", "沉浸体验",
            "沿着歌舞伎町散步，从行人的视角看看城市。",
            "city", demo = true
        ),
        Work(
            "https://www.bilibili.com/video/BV1v1421y7oW/",
            "飞越阿尔卑斯山，换个视角看山脊", "自然", "沉浸体验",
            "一段配着音乐的山间航拍，适合慢慢看。",
            "peak", demo = true
        ),
        Work(
            "https://sspai.com/post/77993",
            "一个 App 是怎样诞生的：「事线」背后的故事", "编程", "开发日志",
            "从实际需求出发，读读开发者做产品时的思考。",
            "desk", demo = true
        ),
        Work(
            "https://github.com/google-ai-edge/gallery",
            "在手机上试跑本地模型，比较推理速度", "AI", "开源示例",
            "Google AI Edge Gallery 把端侧对话和性能测试放在同一款应用里，适合了解如何在自己的设备上比较模型。",
            "pc", demo = true
        ),
        Work(
            "https://github.com/ggml-org/llama.cpp",
            "从 llama.cpp 看懂本地模型怎样跑起来", "AI", "开源工具",
            "从项目的命令行示例入手，了解 C++ 推理工具如何在本地加载模型并生成文字。",
            "desk", demo = true
        ),
    )
}
