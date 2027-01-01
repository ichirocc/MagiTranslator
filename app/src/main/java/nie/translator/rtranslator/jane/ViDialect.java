package nie.translator.rtranslator.jane;

import static nie.translator.rtranslator.jane.SourceWords.OPEN;
import static nie.translator.rtranslator.jane.SourceWords.W;
import static nie.translator.rtranslator.jane.SourceWords.words;

/**
 * vi->ja: 南部（ホーチミン市など）と北中部（ゲアン省など）の言い方を、モデルが学んだ標準の言い方に直す（モデルが読む文だけ。画面と履歴は話したまま）。
 * いまの本番の翻訳モデルは、こうした語を別の語に読む（自作の文、2026-12-23）:
 * Bố tôi bị té（父が転びました）→「父が亡くなりました」、Bà ngủ hổng được（眠れません）→「ぐっすり眠れました」、Bà vô nhà đi（家に入って）→「家を出て行きました」、
 * Ba tôi bị cao huyết áp（父は高血圧です）→「3人の家族は高血圧です」、Bà bị phỏng tay（手をやけどしました）→「手にたこができました」。
 * 別の意味もある語（hông = 〜ない・腰、má = 母・頬、ba = 父・3、vô = 中へ・無、mắc = 高い・かかる）は、前後の語で決まるときだけ直す。
 */
final class ViDialect {
    private ViDialect() {}

    private static final String B = "(?<!\\p{L})", STOP = "\\s*(?:[.,!?…]|$)";
    private static final String PEOPLE = "(?:ông|bà|cô|chú|bác|cụ|anh|chị|em|mẹ|bố|ba|má|cháu|con|tôi|tui|mình|nó)", OWN = "(?:tôi|tui|em|con|cháu|mình)", PARENT = "(?:tôi|tui|em|con|cháu|mình|anh|chị|bạn)";
    // vô before these is "without"; elsewhere the south says it for vào, into
    private static final String VO = "cùng|l[ýí]|ích|căn cứ|lăng|lại(?! (?:đây|nhà|trong|phòng|giường))|thực|lương tâm|độ|cương|trị|thanh|tích sự|kể|công(?! ty| viên| trường| an| việc)|thưởng|đạo|giai cấp|ranh giới|đức|áy náy|thập toàn|niệm|trật tự|kinh|ngần|lo|lối|nước biển|tình|sinh|trùng|khuẩn|hiệu|cảm|số|tư|dụng|hình|gia|trách|nghĩa|vị|duyên|phép|tận|hại|địch|danh|can|tội|hạn|thời hạn|điều kiện|ý|chủ|lễ|ơn|tâm|vọng|biên|tuyến|cớ|chừng|tổ chức|bờ|k[ỷỉ] luật|thức|vàn|giá|bổ|minh|nhiễm"
            + "|cực|song|cơ|sản|sắc|niệu|phúc|thường|định|luân|đạo đức|học|lượng|phương|thần|hậu|nhân|tính|tri|ưu|sự|ngã|vi|bì|chính phủ|đối|khối|khuyết|nhị|hồn|đáy|liêm sỉ|hướng|tiền|cảnh|phạt|não|mục đích|tung|sỉ|mưu|căn(?! (?:phòng|nhà|hộ|bếp|này|kia|đó))";
    // hông is the hip after these, and wherever pain or an injury is spoken of
    private static final String HIP = "(?:đau|nhức|mỏi|tê|buốt|vùng|xương|khớp|gãy|bên|phần|cái|ở|vào|trật|mổ|sưng|bầm|lắc|xoay|đẩy|nâng|ôm|chống|vỗ|quanh|ngang|dưới|trên|từ|của|đập|trúng|va|chụp|nghiêng|bóp|thay|chỏm|ổ|eo|hai|là|đến|tới|chạm|kê|lót|đỡ|cạnh|khu)";
    private static final String HURT = "(?:đau|nhức|mỏi|tê|buốt|sưng|bầm|gãy|trật|mổ|chụp|thay|khớp|xương|viêm|thoái hóa|thoái hoá|xoay|lót|đệm|nghiêng)";
    private static final String BODY = "(?:chân|tay|bụng|đầu|lưng|ngực|họng|cổ|khớp|gối|mắt|răng|tai|mũi|vai|hông|tim|dạ dày|bàn (?:chân|tay)|cả (?:người|chân|tay)|toàn thân|người|mình|ngón|khắp|hai (?:chân|tay|mắt|bàn)|đôi chân|nửa người|một bên (?:chân|tay|người)|các khớp)";
    // the end of what is said to somebody: nha, nha bà, nha bà ơi. A request, no report (rồi, được) and nothing to listen to (kể cho bà)
    private static final String SAID_TO = "(?: (?:ạ|" + PEOPLE + "))?(?: ơi)?" + STOP, NO_REPORT = "(?: (?!(?:cho|để|mà|kể|nói|đọc|hát|mở|bật|và|cùng|không|chưa|đang|muốn|phải|được|rồi|hết|xong|giỏi|ngoan|quá|lắm)" + W + ")\\p{L}+)",
            ASKS = "(?<=^|[.!?,\\n]\\s?)(?:" + PEOPLE + " )?(?:hãy |nhớ |cứ |đừng )?(?:ăn|uống|nằm|ngồi|đứng|nghỉ|ngủ|mặc|cẩn thận|coi chừng|ở|chờ|đợi|tắm|rửa|há|nuốt|nhai|thở|giữ|nắm|vịn|bám|đi|về|gọi|kêu)" + NO_REPORT + "{0,6}";
    // ba and má with nobody named: the father and the mother of the one who speaks, by what they do. What ba counts (ba người, ba viên) is none of these
    private static final String NO_FIGURE = "(?! (?:không|một|hai|ba|bốn|tư|năm|sáu|bảy|bẩy|tám|chín|mười|mươi|trăm|lăm|mấy|số|lần|\\d+)" + W + ")", GOES_ON = "(?= \\p{L})";
    private static final String DOES = "(?: (?:đang|đã|sẽ|sắp|vừa|mới|bị|chưa|cũng|rất|vẫn|ăn|uống|đi|gọi|mất|thích|muốn|mệt|nằm|ngồi|ngủ|để|ngã|té|cần|tên (?:là|gì)|về|vô|vào|khỏe|khoẻ|yếu|buồn|vui|nhớ|thương|dặn|bảo|nói|hỏi|tắm|mặc|dậy|làm|nấu|xem|coi|nghe|biết|đưa|ở|lo|giận|nhập viện|xuất viện|khó thở|chóng mặt|phải (?:uống|đi|nghỉ|ăn|nằm|làm|mổ|tắm|về|ở|nhập))" + W
            + "| (?:không|còn(?! lại" + W + ")|được|cho|ra|lên|xuống|hay)" + W + NO_FIGURE + GOES_ON + "| năm nay (?:(?:được|đã|hơn|ngoài|gần|tròn|mới) )?(?:\\p{L}+ ){0,2}(?:\\p{L}+|\\d+) tuổi" + W + ")";
    // a cheek is swollen or red, and nobody says that of a mother; má bị đau, má có đau không stay open
    /** Ba là bác sĩ, Má là người Huế; not ba là the third point */
    private static final String IS_ONE = " là (?:bác sĩ|y tá|điều dưỡng|hộ lý|giáo viên|thầy giáo|cô giáo|nông dân|ngư dân|công nhân|công an|bộ đội|lính|thợ|kỹ sư|tài xế|nội trợ|cán bộ|cựu|dân|con (?:út|cả|một|trưởng|thứ)|người (?:miền|gốc|hiền|tốt|nóng|khó|dễ|vui|(?-i:\\p{Lu})\\p{L}*))" + W;
    private static final String NO_CHEEK = "(?! (?:(?:bị|hơi|còn|đang|quá|có|không|vẫn|cũng|rất|đã|mới|vừa|hay|hết|được|thấy) ){0,2}(?:sưng|đỏ|hồng|lúm|phồng|hóp|tê|phúng|xệ|ửng|nóng|lạnh|đau|nhức|bầm|trầy|xước|nám|mụn|nẻ|nứt|rách|chảy|bỏng|phỏng|khô|liệt|cứng|rát|ngứa|mềm|căng|bôi|thoa|đắp|chườm|dán|xoa)" + W + ")";
    private static final String WHEN = "(?<=" + B + "(?:hôm (?:nay|qua|kia|trước)|(?:tối|đêm|sáng|trưa|chiều|bữa) (?:nay|qua|mai|hôm qua)|hồi nãy|lúc nãy|ngày mai|dạo này|bây giờ|nếu|khi|lúc|vì|nhưng|mà|sao|chắc|bao giờ|khi nào|chừng nào|để) )";
    private static final String CARES_FOR = "(?:(?<=" + B + "(?:con|em|cháu|tôi|tui|mình|nó|ai|bố|mẹ|ba|má|anh|chị|rất|hay|hãy|đi|rồi|đã|sẽ|đang|để|phải|muốn|không|chưa|cũng|vẫn) )|" + OPEN + ")((?:thương|nhớ|giúp|đưa|chở|dẫn|dắt|thăm|gọi|kêu|đỡ|dìu|chăm|chăm sóc|nuôi|nhắc|đợi|chờ|chào|mời|thưa)(?: cho)?) ";
    private static final String THEN = "(?= (?:lắm|quá|nhiều|đi|về|ăn|uống|tắm|ngủ|dậy|nhé|rồi|ạ|nghe|nha|ra|vào|vô|xuống|lên|ở|khi|mỗi ngày|hôm|ngồi|nằm|tới|đến|khám|với|không|chưa|một tay|một chút|1 tay|xuống xe|qua)" + W + NO_FIGURE + "|" + STOP + ")";
    private static final String BELONGS = "(?<=" + B + "(?:của|cho|với|thay|bên) )(?<!" + B + "(?:cộng|trừ|nhân|chia|gấp) (?:cho|với) )", OWNED = "(?= (?:đây|đâu|ở|rồi|đó|đấy|này|nè|bị|đã|chưa|không|nhé|nha|ạ|ăn|uống|đi|ngủ|tắm|nghe|xem|coi|biết|nghỉ|khỏe|khoẻ|mau|hôm nay|sáng nay|tối nay|để|có|đang)" + W + NO_FIGURE + "|" + STOP + ")";
    private static final Object[][] RULES = {
            // no, not: hổng was read as a hole, hông as the hip
            {words(B + "(?<!(?:lỗ|lổ|chỗ|khoảng|trống|hở|bị|răng|nền|vá|rỗng|điểm) )hổng(?! (?:kiến thức|chân|hoác|hốc)" + W + ")" + W), "không"},
            {words(B + "(?<!" + B + HIP + " )hông(?= (?:sao|biết|muốn|thích|ăn|uống|đi|làm|thấy|cần|hiểu|nghe|nhớ|ngủ|chịu|dám|nổi|cho|nên|tin|thể)" + W + "| còn" + W + "[^.!?\\n]*" + B + "nữa" + W + ")"), "không"},
            {words("(?<=" + B + "(?:" + PEOPLE + "|người|họ|ai) )hông(?= (?:có|được|phải|còn|bị)" + W + ")"), "không"},
            // Hông có gì, hông phải của tôi; but hông có đau không (does the hip hurt), hông bị đau
            {words(B + "(?<!" + B + HIP + " )hông(?= (?:có|được|phải|còn|bị)" + W + ")(?![^.!?\\n]*" + B + "(?:" + HURT + W + "|(?:không|chưa|hông)(?: (?:" + PEOPLE + "|ạ|vậy|nữa))*\\s*(?:\\?|$)))"), "không"},
            {words("(?<=\\p{L} )(?<!" + B + HIP + " )hông(?=(?: (?:" + PEOPLE + "|ạ|hả|vậy|nè|ta))?\\s*\\?)"), "không"},
            {words("(" + B + "có (?:(?!(?:" + HURT + "|lan)" + W + ")\\p{L}+ ){0,3}(?:đến|tới) )hông(?=(?: (?:" + PEOPLE + "|ạ|hả|vậy|nè|ta))?\\s*\\?)"), "$1không"},   // bác sĩ có đến hông?
            // có đau hông?: does it hurt; about the hip one asks "có đau hông không?"
            {words("(" + B + "(?:có|còn|thấy)(?: (?:bị|thấy|còn))? (?:đau|nhức|mỏi|tê|buốt|sưng|rát|ngứa) |" + OPEN + "(?:đau|nhức|mỏi|tê|sưng|rát|ngứa) )hông(?=(?: (?:" + PEOPLE + "|ạ|vậy|nè|ta))?\\s*\\?)"), "$1không"},
            {words("(" + B + "có (?!" + HURT + " hông)(?:\\p{L}+ ){1,3})(?<!" + B + HIP + " )hông(?=" + STOP + ")"), "$1không"},
            {words(B + "nỏ(?= (?:biết|có|được|phải|muốn|ăn|uống|đi|làm|thấy|cần|hiểu|nghe|nhớ|còn|ngủ|chịu|dám|cho|bị)" + W + ")"), "không"},
            // the north of the centre: mô where, răng why, rứa so, chi what, mần do, ni this, bổ to fall
            {words(B + "(?:răng rứa|sao rứa)" + W + "|" + B + "sao dậy(?=\\s*\\?)"), "sao vậy"},
            {words(B + "(?:khi|lúc|bữa) mô" + W), "khi nào"},
            {words("(?<=" + B + "(?:đi|ở|về|đến|tới|chỗ|nơi|đằng|bên|từ|để|ngồi|nằm) )(?<!" + B + "(?:thương|hưởng|lấn|lan) (?:đến|tới) )mô(?=(?: (?:rứa|thế|vậy|hè|đó|đấy|rồi|" + PEOPLE + "))?" + STOP + ")"), "đâu"},
            {words("(?<=" + B + "(?:làm|mần|ăn|uống|nói|mua|cần|muốn|có|để|gặp|tìm|hỏi|bị|cái|chuyện|việc|nghe|xem|coi|đau|nghĩ|gọi|kêu|mặc) )(?-i:chi)(?= (?:rứa|vậy|đó|thế|không|chưa|nữa|hả|hè|mô|mà|cho|" + PEOPLE + ")" + W + "|" + STOP + ")"), "gì"},
            {words(B + "mần răng" + W), "làm sao"},
            {words(B + "mần" + W), "làm"},
            {words(B + "rứa" + W), "thế"},
            {words(B + "(?<!chần )(?:bây )?chừ" + W), "bây giờ"},
            {words(B + "(?:hôm|bữa|ngày) ni" + W), "hôm nay"},
            {words(B + "(sáng|trưa|chiều|tối|đêm|năm|tháng|tuần) ni" + W), "$1 nay"},
            {words(B + "(cái|người|chỗ|bên|con|đứa|thứ|loại) ni" + W), "$1 này"},
            {words(B + "bị bổ(?= (?:rồi|xuống|ngã|ở|trong|gãy|từ)" + W + "|" + STOP + ")"), "bị ngã"},
            {words("(?<=" + B + "(?:phụ|giúp) " + PEOPLE + " )1 tay" + W), "một tay"},
            // phụ em một tay: lend me a hand; read as "my younger sister" (妹さんがこれを持ち歩いています). Not sư phụ, tác dụng phụ, người phụ nữ
            {words(B + "(?<!(?:sư|góa|goá|quả|thai|thiếu|mệnh|tự|đậu|vợ|thầu|dụng|bội|đã|nỡ|hoàng|ứng|hiệp|nghiệm|máy|giờ|vai|phòng|cửa|đường|phần|chi) )phụ(?: giúp)?(?= (?:" + PEOPLE + "(?! ấy(?! một))|mọi người|một tay|1 tay|một chút|chút|tí|xíu|khiêng|bưng|dọn|nấu|lau|rửa|thay|đỡ|đẩy|giữ|bê|xách)" + W + ")"), "giúp"},
            {words("(?<=" + B + PEOPLE + " )phụ(?: giúp)?(?= (?:cho|với)(?: (?:ạ|nhé|nha|đi|" + PEOPLE + "))*\\s*(?:[.,!?]|$))"), "giúp"},
            {words(B + "hỗ trợ(?= (?:em|cháu|con|tôi|mình) (?:với|một|chút|tí|xíu|cái|thay|chuyển|đỡ|nâng|dìu|đẩy|tắm|lật|bế|khiêng|dọn|lau|cho)" + W + ")"), "giúp"},
            {words(B + "mang (?=(?:giày|giầy|dép|ủng)" + W + "(?![^.!?,]* (?:lại đây|đến đây|tới đây|ra đây|qua đây|đến cho|lại cho|ra cho|qua cho|đi giặt|đi sửa|về nhà|theo|(?:vào|đến|lên|sang|qua|ra|xuống) (?:phòng|chỗ|cửa|hành lang|sảnh|giường)(?: [^ .!?,]+){0,3} (?:cho|giúp|giùm|hộ))" + W + "))"), "đi "}, {words(B + "bê(?= (?:cái |chiếc )?(?:bàn|ghế|giường|tủ|thùng|máy)" + W + ")"), "khiêng"},
            {words(B + "mở (?:to (?:tiếng )?(?:cái )?(tivi|ti vi|TV|đài|radio|nhạc)|(?:tiếng )?(?:cái )?(tivi|ti vi|TV|đài|radio|nhạc) to)(?: lên| hơn)*" + W), "vặn to $1$2 lên"},   // the sound, not the picture
            {words(B + "xích(?= (?:ra|lại|qua|vào|sang|lên|xuống)" + W + ")"), "nhích"},   // to move a little; also a chain
            {words(B + "(?:dìa|vìa)(?= (?:nhà|quê|sớm|muộn|trễ|liền|ngay|trước|sau|phòng|bển|đó|đây|chưa|rồi|đi|nghen|nghe|nha|nhé|không|hông|" + PEOPLE + ")" + W + "|" + STOP + ")"), "về"},   // to go home; dìa đường is the edge of the road
            // falls, burns, illness
            {words(B + "té (?:ngã|nhào)" + W), "ngã"},
            {words(B + "té xỉu" + W), "ngất xỉu"},
            {words(B + "té(?! (?:nước|ra|tát|khói|re)" + W + ")" + W), "ngã"},
            {words(B + "(?:mắc|buồn) ói" + W), "buồn nôn"},
            {words(B + "(?:nôn ói|ói mửa|ói)" + W), "nôn"},
            {words(B + "trặc(?= (?:chân|tay|cổ|lưng|khớp|mắt cá)" + W + ")"), "bong gân"},
            {words(B + "(?<!(?:mô|thế|vậy) )phỏng(?! (?:vấn|đoán|theo|chừng|tính|sinh|dịch|tác|ước|có ích|gì)" + W + ")" + W + "(?!(?<!" + B + "(?:bị|vết|hết|sợ|đỡ) phỏng)\\s*\\?)"), "bỏng"},
            {words(B + "vọp bẻ" + W), "chuột rút"},
            {words(B + "tuột(?= (?:huyết áp|đường huyết)" + W + ")"), "tụt"},
            {words(B + "(?:mất|sụt|xuống|tụt) k[ýí](?= (?:nhiều|quá|rồi|lắm|dữ|liên)" + W + "|" + STOP + ")"), "sụt cân"},
            {words(B + "(giảm|tăng|lên) k[ýí](?= (?:nhiều|quá|rồi|lắm|dữ|liên)" + W + "|" + STOP + ")"), "$1 cân"},
            {words(B + "ốm dậy" + W), "khỏi ốm"},
            {words(B + "bịnh" + W), "bệnh"},
            {words(OPEN + "đàm(?=(?: (?:của )?" + PEOPLE + "(?: ấy)?)?(?: (?:hơi|rất|bị|vẫn))? (?:màu|có|lẫn|đặc|loãng|nhiều|vàng|xanh|trắng|dính)" + W + ")"), "đờm"},
            {words(B + "sạn(?= (?:thận|mật|bàng quang|niệu)" + W + ")"), "sỏi"},
            {words(B + "phong thấp" + W), "thấp khớp"},
            {words(B + "ruột dư" + W), "ruột thừa"},
            {words(B + "cùi (?:chỏ|trỏ)" + W), "khuỷu tay"},
            {words(B + "nhức(?= đầu gối" + W + ")"), "đau"},
            {words(B + "mắc xương" + W), "hóc xương"},
            {words(B + "say xỉn" + W), "say rượu"},
            {words(B + "(?<!(?:da|răng|màu|tóc|vàng|tối|đen|xám|mờ) )xỉn(?! (?:màu|đi|lại)" + W + ")" + W), "say"},
            // everyday words
            {words(B + "kiếng" + W), "kính"},
            // read as a mosquito (蚊で食べます), a fridge, a sticking plaster, a nap (made-up sentences, 2026-12-31)
            {words(B + "muỗng" + W), "thìa"}, {words(B + "máy lạnh" + W), "điều hòa"}, {words(B + "hồ dán" + W), "keo dán"}, {words(B + "ngủ nướng" + W), "ngủ dậy muộn"},
            // Mai bị cúp nước từ chín giờ: tomorrow; read as May (5月9時). With đã, rồi, hôm qua it is the name; other "Mai ... từ N giờ" can be a person, so not here
            {words(OPEN + "mai(?= (?:bị |sẽ |lại )?(?:cúp|cắt|mất) (?:nước|điện)" + W + ")(?![^.!?\\n]*" + B + "(?:đã|rồi|vừa|mới|hôm qua|hôm nay|xong)" + W + ")"), "ngày mai"},
            // the water is cut off: mất nước is also "dehydrated" (明日は8時から脱水症状になります)
            {words("(?<=" + B + "(?:(?:ngày|sáng|trưa|chiều|tối) mai|(?:hôm|sáng|trưa|chiều|tối) nay) (?:bị |sẽ |lại )?)(?:cúp|mất)(?= nước" + W + ")"), "cắt"}, {words(B + "(?:cúp|cúp mất)(?= điện" + W + ")"), "mất"},
            {words(B + "thi rớt" + W), "thi trượt"},
            {words(B + "rớt(?= (?:môn|đại học|kỳ thi|trường|phỏng vấn)" + W + ")"), "trượt"},
            {words(B + "(?<!(?:rơi|giá|mạng|mạng bị) )rớt(?! (?:mùng tơi|mạng|giá)" + W + ")" + W), "rơi"},
            {words(B + "bể(?= (?:nước )?ối" + W + ")"), "vỡ"},   // the waters broke
            {words("(?<=" + B + "(?:làm|rơi|đánh|đập|bị|ngã|ly|cốc|chén|bát|tô|dĩa|đĩa|kính|kiếng|bình|nước|hoa|chai|gương|trứng|đã|sắp|mới) )bể(?! (?:bơi|nước|cá|phốt|chứa|tắm|sục|lọc|lửa|phun|cạn|đầy|bẩn|sạch)" + W + ")" + W + "|" + B + "bể(?= (?:đầu|mặt|gối|bụng|nát|tan)" + W + ")"), "vỡ"},
            {words(B + "(?!(?-i:(?<=\\p{L} )Vô \\p{Lu}))vô(?! (?:" + VO + ")" + W + ")(?<!hư vô)" + W), "vào"},
            {words(B + "quẹo" + W), "rẽ"},
            {words(B + "(?:cố )?ráng(?! (?:chiều|hồng|mỡ|vàng|đỏ)" + W + ")" + W), "cố gắng"},
            {words(B + "(?<!hái )lượm" + W), "nhặt"},
            {words(B + "mệt đừ" + W), "mệt lử"},
            {words(B + "(?<!(?:mau|lanh|nhanh|tay) )lẹ(?: lẹ)?" + W), "nhanh"},
            {words(B + "(?<!(?:xục|lục|sục) )(?:nói |ba )?xạo" + W), "nói dối"},
            {words("(?<=" + B + "(?:đừng|bị|hay|cứ|không được|sẽ|đã|mới|vừa) )la(?= (?:" + PEOPLE + "|hoài|rồi)" + W + "|" + STOP + ")"), "mắng"},
            {words("(?<=" + B + "bị (?:con|vợ|chồng|mẹ|má|bố|ba|sếp|chủ|người ta) )la" + W), "mắng"},
            {words(B + "rờ" + W), "sờ"},
            {words(B + "cột(?= (?:dây|tóc|giày|lại|chặt)" + W + ")"), "buộc"},
            {words(OPEN + "kiếm(?= (?:giúp|giùm|dùm|hộ|cho|cái|coi|xem)" + W + ")"), "tìm"},
            // kêu em mở cửa: told me to; as "called me" it was read 事務所に呼び出してください
            {words(B + "kêu(?= " + PEOPLE + " (?:(?:đi|lên|xuống|ra|vào|vô|về|qua|sang) \\p{L}|(?:ở lại|mua|dọn|rửa|lau|mở|đóng|lấy|mang|đem|làm|viết|nấu|giặt|quét|trực|chờ|đợi|nghỉ|uống|ăn|ngồi|nằm|ngủ|thay|đo|đẩy|giúp|tắt|bật)" + W + "))"), "bảo"},
            {words(B + "kêu(?= (?:" + PEOPLE + "|bác sĩ|bác sỹ|y tá|điều dưỡng|xe|cứu thương|cấp cứu|người|ai)" + W + "(?! (?:đau|mệt|khó|nhức|rên)" + W + "))(?<!(?:tiếng|bị) kêu)"), "gọi"},
            {words(B + "(?<!(?:bị|chịu|thua|phần|hơn|lợi) )thiệt(?! (?:hại|thòi|mạng|thân|hơn|đơn|kép|chứ|thì|nhất|lợi)" + W + ")" + W), "thật"},
            {words("(?:" + OPEN + "|(?<=(?:đến|tới) ))chừng nào(?=[^.!?]*\\?)(?![^.!?]*chừng (?:đó|nấy|ấy)" + W + ")"), "khi nào"},
            {words(OPEN + "hôm rồi" + W), "hôm trước"},
            {words(OPEN + "(?:chút |một )?(?:xíu|xí) nữa(?! (?:là|thì|thôi|đi|nhé|nha|nào)" + W + "|" + STOP + ")" + W), "lát nữa"},
            {words("(?<=" + B + "(?:cái|chiếc|quên|mất|rơi|tìm|trong|lấy|móc) )bóp(?! (?:vai|chân|tay|lưng|cổ|cho|nghẹt|còi|cò|nát|méo|nhẹ|mạnh|chặt|chết)" + W + ")" + W), "ví"},
            {words("(?<=\\p{L} )(?<!" + B + "(?:" + PEOPLE + "|bé|buồn|thắc|vướng|khúc) )mắc(?= (?:quá|lắm|hơn|nhất|tiền|dữ)" + W + ")"), "đắt"},
            {words(B + "mất tiêu" + W), "mất"},
            {words(B + "va-li" + W), "va li"},
            {words(B + "(?:nhà cầu(?! (?:xin|nguyện|hôn|cứu|mong|khẩn|thang|khỉ|vồng|kinh)" + W + ")|cầu tiêu)" + W), "nhà vệ sinh"},
            {words(B + "(?<!(?:hình|quai|khối|hàng|hạt|tế bào) )nón(?! lá" + W + ")" + W), "mũ"},
            {words(B + "áo lạnh" + W), "áo ấm"},
            {words(B + "bột ngọt" + W), "mì chính"},
            {words(B + "con nít" + W), "trẻ con"},
            {words(B + "(?:nghen|hén)" + W), "nhé"},
            // Bà uống thuốc nha: a request; read as 薬を飲みました, nhớ mang kính nha as 忘れました (the phone's own model, 8 of 25 made-up sentences, nhé 1, 2026-12-30)
            {words(B + "(?<!" + B + "(?:mạch|kẹo|nguyên) )nh[aá](?=" + SAID_TO + ")"), "nhé"},
            // hen is asthma too (bị hen, cơn hen)
            {words(B + "(?<!" + B + "(?:bị|cơn|bệnh|thuốc|chữa|trị|mắc|có|lên|của|hay|là|ho|và|do|vì|với|suyễn|tiền sử|phế quản) )hen(?=" + SAID_TO + ")"), "nhé"},
            // Bà nằm yên nghe, Mình đi tắm ha, Bà uống nước nè: the same in a request; read as 静かに聞いています, 飲みましたね. kể cho bà nghe, nằm nghe nhạc: to listen
            {words("(" + ASKS + ") (?:nghe|(?<!\\d )ha)(?=" + SAID_TO + ")"), "$1 nhé"},
            {words("(?<=^|[.!?\\n]\\s?)((?:ông|bà|bác|cụ|cô|chú) (?:uống|ăn|cầm|nhìn|xem|ngồi|nằm|nắm|vịn|bám|mặc|đội|há)" + NO_REPORT + "{0,5}) nè(?=" + SAID_TO + ")"), "$1 nhé"},
            {words(B + "(?:li hôn|l[iy] dị)" + W), "ly hôn"},
            // the family: ba is also three, má the cheek; anh ba is the second eldest brother
            {words(B + "anh (?:hai|ba|tư|năm|sáu|bảy|tám|chín|út)(?= (?:tôi|tui)" + W + ")"), "anh trai"},
            {words(B + "chị (?:hai|ba|tư|năm|sáu|bảy|tám|chín|út)(?= (?:tôi|tui)" + W + ")"), "chị gái"},
            // ngoại alone: the grandmother; not khoa ngoại (surgery), thuốc ngoại (imported medicine)
            {words("(?:" + OPEN + "|(?<=" + B + "(?:của|cho|với|thăm|gặp|nhớ|gọi|đưa|dẫn|chăm|chăm sóc|nuôi|và|nhờ|giúp|khi|lúc|hồi|vì|do|nhưng|mà|hôm qua|hôm nay|bữa nay) ))ngoại(?= " + OWN + W + ")"), "bà ngoại"},
            {words(B + "(?:ba|tía) (?:má|mẹ)(?= " + PARENT + W + "|" + STOP + ")"), "bố mẹ"},
            {words(B + "(?<!(?:thứ|tháng|ngày|mùng|mồng|cả|lần|hàng|bảng|hạng|số|con|hai|năm|bốn|mười|mươi|linh|lẻ|trăm|tầng|lầu|lớp|câu|khoa|khu|quý|tập|cấp|nhóm|mũi|liều|tổ|ca|nhất|nhì|là|anh|chị|cậu|dì|chú|cô|bác|em|ông|bà|người|đứa) )(?:ba|tía)(?= (?:tôi|tui)" + W + ")"), "bố"},
            {words(OPEN + "(?:ba|tía)(?= " + PARENT + " (?:bị|năm nay|có khỏe|có khoẻ|khỏe|khoẻ|bao nhiêu|làm nghề|làm gì|tên|mất|mới mất|vừa mất|đã mất|là|nằm viện|thích|dặn|dạy|thương|không|già|gọi điện|đang (?:nằm viện|nằm bệnh viện|ốm|bệnh|mệt|điều trị|sống|làm)|(?:được |đã |gần |hơn )?(?:\\p{L}+ ){1,3}tuổi|ở (?-i:\\p{Lu})\\p{L}*)" + W + ")"), "bố"},
            {words(B + "(?<!(?:gò|hai|bên|đôi|lên|vào|trên|thơm|hôn|véo|bẹo|tát|đập|xoa|sờ|chạm|má|rau|rễ|giấy) )má(?= " + PARENT + W + "(?! bé" + W + ")(?! (?:bị |đang |hơi )?(?:sưng|đỏ|hồng|lúm|phồng|hóp|tê|phúng|xệ|ửng|nóng|trái|phải|trắng|mềm|căng)" + W + "(?! " + BODY + W + ")))"), "mẹ"},
            {words(OPEN + "má(?= (?:bị |đang |hơi |cứ )?(?:sưng|đỏ|tê|nóng|đau|nhức|mỏi) " + BODY + W + ")"), "mẹ"},   // má bị đau bụng: the mother
            // Ba bị đau chân, Ba mất rồi: my father; read as 3人が足を痛めています, 3人は亡くなりました (30 of 38 made-up sentences, with bố 2; 2026-12-31). Má mất rồi: 顔がありません (25 of 38, with mẹ none)
            {words(B + "(?:ba|tía) (với|và) (?:má|mẹ)" + W), "bố $1 mẹ"}, {words(B + "(?:má|mẹ) (với|và) (?:ba|tía)(?=" + DOES + "|" + STOP + ")"), "mẹ $1 bố"},
            {words(B + "(?:ba|tía) (?:má|mẹ)(?=" + DOES + ")"), "bố mẹ"},
            {words("(?:(?<!" + B + "hai,\\s?)" + OPEN + "|" + WHEN + ")(?:ba|tía)(?=" + DOES + "| (?:có|phải|đau|nhức|mỏi|sốt|ho)" + W + NO_FIGURE + ")"), "bố"}, {words("(?<=^|[.!?\\n]\\s?)(?:ba|tía)(?=" + IS_ONE + ")"), "bố"},
            {words("(?:" + OPEN + "|" + WHEN + ")má(?=" + DOES + "|" + IS_ONE + "| năm nay (?:yếu|khỏe|khoẻ|già|mệt|hay|không|chưa|bị|được|vẫn|đã|ăn|đi|ít|buồn|vui|gầy|ốm)" + W + "| (?:sốt|ho|có (?:khỏe|khoẻ|bị|ăn|muốn|sao|mệt|cần|ở|đi|uống|ngủ|về|biết|nhớ|thích))" + W + ")" + NO_CHEEK), "mẹ"},
            {words(CARES_FOR + "(?:ba|tía)" + THEN), "$1 bố"}, {words(CARES_FOR + "má" + THEN), "$1 mẹ"},
            {words(BELONGS + "(?:ba|tía)" + OWNED), "bố"}, {words(BELONGS + "má" + OWNED + NO_CHEEK), "mẹ"},
            {words(OPEN + "(?:ba|tía)(?= ơi" + W + ")"), "bố"},
            {words(OPEN + "má(?= ơi" + W + ")"), "mẹ"},
            {words(B + "(?:bên |hai bên )?(?<!gò )má(?=(?: (?:trái|phải|bên trái|bên phải))?(?: " + PEOPLE + ")? (?:bị |đang |hơi )?(?:sưng|đỏ|lúm|phồng|hóp|tê|phúng|xệ|ửng)" + W + "(?! " + BODY + W + ")| (?:trái|phải)" + W + ")"), "gò má"},
            {words(B + "tui" + W), "tôi"},
    };

    /** the sentence in the standard words; the sentence itself when nothing changes */
    static String standard(String text) {
        return Boolean.parseBoolean(System.getProperty("jane.viDialect", "true")) ? SourceWords.apply(RULES, text) : text;
    }
}
