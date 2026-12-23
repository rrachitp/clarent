package dev.rrachitp.mtl.core.fixtures

/** English for every sentence on the OCR and text removal fixture pages, of the length a real translation has. Own work (MIT). */
object FixtureEnglish {
    private val lines =
        mapOf(
            "Hey, do you know what that star is called?" to listOf("ねえ、あの星の名前知ってる？", "你知道那颗星星叫什么名字吗？", "你知道那顆星星叫什麼名字嗎？"),
            "Don't think this is over!" to listOf("これで終わりだと思うなよ", "别以为这样就结束了", "別以為這樣就結束了"),
            "All right, let's come up with a plan." to listOf("よし、作戦を考えよう", "好，我们来想个对策", "好，我們來想個對策"),
            "I never expected you, of all people, to come." to listOf("まさか君が来るとは思わなかった", "没想到来的人竟然是你", "沒想到來的人竟然是你"),
            "It's not your fault." to listOf("あなたのせいじゃないわ", "这不是你的错", "這不是你的錯"),
            "Quiet! I think someone's in there." to listOf("静かに！誰かいるみたい", "安静！好像有人在里面", "安靜！好像有人在裡面"),
            "Why don't we talk about it over a cup of coffee?" to listOf("コーヒーでも飲みながら話そうか", "边喝咖啡边聊吧", "邊喝咖啡邊聊吧"),
            "Meanwhile, in the northern forest..." to listOf("同じ頃、北の森では", "与此同时，北边的森林里", "與此同時，北邊的森林裡"),
            "It looks like rain. Take an umbrella with you." to listOf("雨が降りそうだから傘を持っていけ", "看样子要下雨，把伞带上", "看樣子要下雨，把傘帶上"),
            "The next day, after school" to listOf("翌日の放課後", "第二天放学后", "第二天放學後"),
            "Teacher, I have a question!" to listOf("先生、質問があります！", "老师，我有问题！", "老師，我有問題！"),
            "Go straight down this road and you should reach the station." to listOf("この道をまっすぐ進めば駅に着くはずだ", "沿着这条路一直走就到车站了", "沿著這條路一直走就到車站了"),
            "It's dangerous from here on. Get back!" to listOf("ここから先は危険だ、下がれ", "前面很危险，快退后", "前面很危險，快退後"),
            "Hmph. Ridiculous." to listOf("ふん、くだらん", "哼，真无聊", "哼，真無聊"),
            "Huh? Are you serious?" to listOf("え、本気で言ってるの？", "咦，你是认真的吗？", "咦，你是認真的嗎？"),
            "Master, please teach me the way of the sword." to listOf("師匠、剣の修行をお願いします", "师父，请教我剑法", "師父，請教我劍法"),
            "You haven't forgotten the promise we made yesterday, have you?" to listOf("昨日の約束、忘れてないよね？", "昨天的约定，你没忘记吧？", "昨天的約定，你沒忘記吧？"),
            "If we don't hurry, we'll miss the train!" to listOf("急がないと電車に遅れるぞ", "再不快点就赶不上电车了", "再不快點就趕不上電車了"),
            "I don't know what to tell you." to listOf("そんなこと言われても困ります", "你这么说我也很为难", "你這麼說我也很為難"),
            "There's an old legend in this town." to listOf("この町には古い言い伝えがある", "这座小镇有个古老的传说", "這座小鎮有個古老的傳說"),
            "I will never, ever give up!" to listOf("俺は絶対にあきらめない！", "我绝对不会放弃的！", "我絕對不會放棄的！"),
            "I've known about it for a long time." to listOf("ずっと前から気づいていたんだ", "其实我早就发现了", "其實我早就發現了"),
            "Did you see something outside the window?" to listOf("窓の外に何か見えなかった？", "窗外刚才是不是有东西？", "窗外剛才是不是有東西？"),
            "What did the letter say?" to listOf("手紙には何と書いてあった？", "那封信上写了什么？", "那封信上寫了什麼？"),
            "You ate the pudding in the fridge, didn't you?" to listOf("冷蔵庫のプリン食べたでしょ", "冰箱里的布丁是你吃的吧", "冰箱裡的布丁是你吃的吧"),
            "I'm so hungry..." to listOf("お腹すいたなあ…", "肚子好饿啊……", "肚子好餓啊……"),
            "My little brother seems to have a fever." to listOf("弟が熱を出したらしいの", "弟弟好像发烧了", "弟弟好像發燒了"),
            "Please give me one more chance." to listOf("もう一度だけチャンスをください", "请再给我一次机会", "請再給我一次機會"),
            "Boom" to listOf("ドン", "砰", "轟隆", "轰隆"),
            // Thin bubbles with long words (tools/fixtures/quality_pages.py).
            "Besides, that's impossible." to listOf("それに、無理だよ", "而且，这不可能"),
            "Unbelievable!" to listOf("信じられない！", "难以置信！"),
            "That was dangerous." to listOf("危ないところだった", "刚才真危险"),
            "What a mysterious story." to listOf("不思議な話だね", "真是奇怪的故事"),
            "Everything is perfectly fine." to listOf("全部大丈夫だ", "一切都没问题"),
            "Naturally, we're going together." to listOf("もちろん一緒に行く", "当然一起去"),
            "Nobody understands it." to listOf("誰にも分からない", "谁也不明白"),
            "Suddenly they disappeared." to listOf("突然いなくなった", "突然就不见了"),
            "Splash" to listOf("哗啦", "嘩啦"),
        )

    private val bySource = lines.flatMap { (english, sources) -> sources.map { it to english } }.toMap()

    fun of(source: String): String = requireNotNull(bySource[source]) { "no English for '$source'" }
}
