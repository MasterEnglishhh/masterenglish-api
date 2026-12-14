"""Nội dung tự soạn cho TOEIC Full Test 02, phần Đọc. Đáp án đúng luôn đứng đầu; generator xáo vị trí."""

# Part 5: (câu, [4 đáp án], giải thích)
PART5 = [
    ("All visitors must sign in ------- entering the laboratory.", ["before", "until", "unless", "although"], "'before + V-ing': ký tên trước khi vào."),
    ("The marketing team worked ------- to finish the campaign on time.", ["efficiently", "efficient", "efficiency", "more efficient"], "Cần trạng từ bổ nghĩa cho động từ 'worked'."),
    ("Ms. Tran will present ------- findings at the next board meeting.", ["her", "she", "hers", "herself"], "Cần tính từ sở hữu đứng trước danh từ."),
    ("The warranty covers any defect that ------- within two years of purchase.", ["appears", "appear", "appearing", "to appear"], "Chủ ngữ 'that' thay cho 'any defect' số ít."),
    ("Employees are ------- to wear safety helmets on the construction site.", ["required", "requiring", "requirement", "require"], "Cấu trúc bị động 'be required to'."),
    ("Because of the storm, the outdoor concert has been ------- until next Saturday.", ["postponed", "reduced", "declined", "prevented"], "'postpone until': hoãn đến."),
    ("The new printer is considerably ------- than the old model.", ["faster", "fast", "fastest", "fastly"], "So sánh hơn với 'than'."),
    ("Please submit your application ------- the end of the month.", ["by", "at", "since", "among"], "'by' chỉ hạn chót."),
    ("------- the budget was limited, the design team produced excellent results.", ["Although", "Despite", "However", "Because of"], "Sau chỗ trống là mệnh đề chỉ sự tương phản."),
    ("The hotel offers a free shuttle for the ------- of its guests.", ["convenience", "convenient", "conveniently", "convene"], "Sau mạo từ cần danh từ."),
    ("Mr. Okafor has worked in the accounting department ------- 2019.", ["since", "for", "during", "from"], "Hiện tại hoàn thành đi với 'since' + mốc thời gian."),
    ("Our technicians can usually ------- the problem over the phone.", ["resolve", "persist", "occur", "consist"], "'resolve a problem': giải quyết vấn đề."),
    ("The manager asked that each report ------- reviewed by a second person.", ["be", "is", "was", "being"], "Giả định thức sau 'asked that'."),
    ("Sales of electric bicycles have increased ------- over the past year.", ["steadily", "steady", "steadiness", "steadier"], "Cần trạng từ bổ nghĩa cho 'increased'."),
    ("Anyone ------- wishes to join the committee should contact Ms. Hall.", ["who", "which", "whose", "whom"], "Đại từ quan hệ chỉ người làm chủ ngữ."),
    ("The company will ------- a satisfaction survey to all customers next week.", ["distribute", "attend", "arrive", "respond"], "'distribute a survey to': gửi khảo sát đến."),
    ("Neither the supervisor ------- the assistants were aware of the change.", ["nor", "or", "and", "but"], "Cặp 'neither ... nor'."),
    ("The renovation is expected to be ------- by early autumn.", ["completed", "completing", "completion", "completely"], "Bị động sau 'to be'."),
    ("Ticket prices vary ------- on the date of travel.", ["depending", "depend", "dependent", "depended"], "'depending on': tùy theo."),
    ("The factory has introduced several measures to reduce ------- waste.", ["unnecessary", "unnecessarily", "necessity", "necessitate"], "Cần tính từ trước danh từ 'waste'."),
    ("If the package ------- today, we will notify you immediately.", ["arrives", "will arrive", "arrived", "had arrived"], "Điều kiện loại 1: mệnh đề 'if' dùng hiện tại."),
    ("The director praised the staff for their ------- to quality.", ["commitment", "committee", "commission", "comment"], "'commitment to': sự tận tâm với."),
    ("Parking is available ------- the building for a small fee.", ["behind", "between", "into", "onto"], "'behind the building': phía sau tòa nhà."),
    ("Ms. Ferrari reviewed the contract ------- before signing it.", ["carefully", "careful", "care", "caring"], "Trạng từ chỉ cách thức."),
    ("The museum is ------- closed on Mondays, except during public holidays.", ["usually", "ever", "yet", "ago"], "Trạng từ tần suất phù hợp nghĩa."),
    ("To ensure freshness, the bakery delivers its bread ------- after baking.", ["immediately", "immediate", "immediacy", "more immediate"], "Trạng từ đứng trước 'after'."),
    ("The seminar was so ------- that many participants asked for a follow-up.", ["informative", "inform", "information", "informatively"], "'so + tính từ + that'."),
    ("Mr. Silva is one of the most ------- architects in the region.", ["respected", "respecting", "respect", "respectfully"], "Phân từ quá khứ làm tính từ chỉ người được kính trọng."),
    ("The updated policy applies to full-time and part-time workers -------.", ["alike", "likely", "likewise to", "similar"], "'A and B alike': cả A lẫn B."),
    ("Customers may return unused items ------- they keep the original receipt.", ["provided that", "in spite of", "so as to", "rather than"], "'provided that': miễn là."),
]

# Part 6: văn bản dùng {1}..{4} cho chỗ trống; mỗi chỗ trống một bộ 4 đáp án
PART6 = [
    {"kind": "EMAIL", "header": {"from": "facilities@example.com", "to": "all-staff@example.com", "subject": "Heating system maintenance", "date": "3 October"},
     "paragraphs": ["Dear colleagues, our building's heating system will be {1} on Saturday, 9 October. Technicians will be on site from 8:00 A.M. until about noon.",
                    "During this time, offices may feel {2} than usual. {3} If you plan to work that morning, please dress warmly.",
                    "We apologize for any inconvenience and thank you for your {4}."],
     "blanks": [(["inspected", "inspecting", "inspection", "inspector"], "Bị động tương lai 'will be inspected'."),
                (["cooler", "cool", "coolest", "coolly"], "So sánh hơn với 'than'."),
                (["Hot water will also be unavailable for part of the morning.", "The cafeteria has introduced a new lunch menu.", "Your vacation request has been approved.", "The parking lot was repainted last year."], "Câu liên quan đến ảnh hưởng của việc bảo trì."),
                (["understanding", "understand", "understandable", "understood"], "Sau tính từ sở hữu cần danh từ.")]},
    {"kind": "LETTER", "header": {"from": "Northside Public Library", "to": "Ms. Dana Whitfield", "date": "14 March"},
     "paragraphs": ["Dear Ms. Whitfield, thank you for {1} to volunteer at the Northside Public Library. We were pleased to read about your experience as a teacher.",
                    "We would like to invite you to a short orientation on 22 March. {2} The session will take about an hour.",
                    "Our reading program for children is {3} in need of helpers, so we hope you will consider it. Please confirm your attendance {4} 18 March."],
     "blanks": [(["offering", "offer", "offered", "offers"], "Sau giới từ 'for' dùng V-ing."),
                (["It will be held in the community room on the second floor.", "Your overdue books should be returned promptly.", "The library was founded by a local family.", "We no longer accept donated magazines."], "Câu bổ sung nơi tổ chức buổi định hướng."),
                (["especially", "special", "specialty", "specialize"], "Trạng từ nhấn mạnh 'in need of'."),
                (["by", "on to", "during", "until"], "Hạn chót dùng 'by'.")]},
    {"kind": "ARTICLE", "title": "Bakery Expands to Second Location",
     "paragraphs": ["Millstone Bakery, known for its sourdough loaves, will open a second shop this summer. Owner Paulo Mendes said the decision was {1} by strong customer demand.",
                    "\"People have been driving across town to visit us,\" he said. \"{2}\"",
                    "The new shop on Oak Street will {3} twelve employees. It will offer the same breads as the original, {4} a small selection of soups and salads."],
     "blanks": [(["driven", "drive", "driving", "drives"], "Bị động 'was driven by'."),
                (["We wanted to make it easier for them.", "We plan to stop selling bread.", "Our ovens were installed by a friend.", "The weather has been unusual lately."], "Câu nối ý khách phải đi xa."),
                (["employ", "apply", "supply", "reply"], "'employ': tuyển dụng, sử dụng lao động."),
                (["as well as", "so that", "even though", "in case"], "'as well as': cũng như.")]},
    {"kind": "NOTICE", "title": "New Recycling Guidelines",
     "paragraphs": ["Beginning 1 May, all residents of Linden Court must sort household waste into three bins. Green bins are {1} for food scraps and garden waste.",
                    "Blue bins accept paper, glass, and metal. Please rinse containers {2} placing them in the bin. {3}",
                    "Collection days will remain {4}. Questions may be directed to the building manager."],
     "blanks": [(["reserved", "reserving", "reservation", "reserve"], "Bị động 'are reserved for'."),
                (["before", "so", "than", "whereas"], "Rửa trước khi bỏ vào thùng."),
                (["Items that cannot be recycled belong in the black bin.", "The swimming pool opens in June.", "Rent is due on the first of each month.", "Our lobby furniture was recently replaced."], "Câu hoàn chỉnh hướng dẫn ba loại thùng."),
                (["unchanged", "unchanging to", "change", "changeably"], "Tính từ sau 'remain'.")]},
]


def p(text):
    return {"type": "paragraph", "inlines": [{"type": "text", "text": text}]}


def doc(kind, paragraphs, title=None, header=None):
    body = {"document_kind": kind, "blocks": [p(t) for t in paragraphs]}
    if title:
        body["title"] = title
    if header:
        body["header"] = header
    return ("RICH_TEXT", body)


def table(title, headers, rows):
    return ("TABLE", {"title": title, "headers": headers, "rows": rows})


def chat(channel, title, messages):
    return ("CHAT", {"channel": channel, "title": title, "messages": [
        {"anchor": f"m{i}", "author": a, "time": t, "text": x} for i, (a, t, x) in enumerate(messages, 1)]})


def mail(frm, to, subject, date, *paragraphs):
    return doc("EMAIL", paragraphs, header={"from": frm, "to": to, "subject": subject, "date": date})


# Part 7: materials và questions (câu hỏi, [4 đáp án], giải thích[, loại[, câu cần chèn]])
PART7 = [
    # --- Đơn đoạn: 2, 2, 2, 2, 3, 3, 3, 4, 4, 4 câu ---
    {"materials": [doc("NOTICE", ["The third-floor kitchen will be closed from 12 to 14 August while new cabinets are installed.", "Staff may use the kitchen on the second floor. Please remove any food from the third-floor refrigerator by 11 August; items left behind will be discarded."], title="Kitchen Closure")],
     "questions": [("Why will the kitchen be closed?", ["Cabinets are being installed.", "A refrigerator is broken.", "The floor is being cleaned.", "A private event is planned."], "Đoạn đầu nêu lắp tủ mới."),
                   ("What should staff do by 11 August?", ["Take their food out of a refrigerator", "Move to the second floor", "Return kitchen keys", "Order new cabinets"], "Cần lấy đồ ăn ra khỏi tủ lạnh.")]},
    {"materials": [chat("TEXT_MESSAGE", "Delivery update", [("Lena Voss", "9:12 A.M.", "The florist is here, but the front door of the event hall is locked."), ("Omar Diallo", "9:14 A.M.", "Send them around to the side entrance. I'm unlocking it now."), ("Lena Voss", "9:15 A.M.", "You're a lifesaver."), ("Omar Diallo", "9:17 A.M.", "Tell them to put the arrangements on the round tables.")])],
     "questions": [("What problem does Ms. Voss report?", ["A door is locked.", "Flowers are damaged.", "A delivery is late.", "Tables are missing."], "Cửa trước hội trường bị khóa."),
                   ("At 9:15 A.M., what does Ms. Voss mean when she writes, \"You're a lifesaver\"?", ["She is grateful for the quick help.", "Mr. Diallo works in a hospital.", "She needs safety equipment.", "She wants Mr. Diallo to leave."], "Cô cảm ơn vì được giúp ngay.", "INTENT")]},
    {"materials": [doc("ADVERTISEMENT", ["Sparkle Home Cleaning now serves the Westbrook area. Choose weekly, biweekly, or one-time visits. All supplies are included, and our staff are fully insured.", "Book your first visit before 30 November and receive 20 percent off. Call 555-0142 or visit our website."], title="A Cleaner Home Without the Work")],
     "questions": [("What is included in the service?", ["Cleaning supplies", "Window repair", "Laundry pickup", "Garden care"], "Quảng cáo ghi 'All supplies are included'."),
                   ("How can a customer receive a discount?", ["By booking before a certain date", "By choosing weekly visits", "By referring a neighbor", "By paying in cash"], "Đặt trước 30/11 được giảm 20%.")]},
    {"materials": [doc("INFORMATION", ["The Riverside Trail will extend two kilometers south to Mill Pond. Construction begins in April and is scheduled to finish in September.", "While work is under way, the south parking area will be unavailable. Visitors should park at the visitor center."], title="Trail Extension Project")],
     "questions": [("What is the purpose of the information?", ["To describe a construction project", "To announce a race", "To sell park memberships", "To recruit park rangers"], "Thông báo dự án kéo dài đường mòn."),
                   ("Where should visitors park during the work?", ["At the visitor center", "At Mill Pond", "In the south parking area", "Along the trail"], "Đỗ xe ở trung tâm du khách.")]},
    {"materials": [mail("orders@example.com", "k.bauer@example.com", "Your order #4471", "6 February", "Dear Mr. Bauer, thank you for your order of two office chairs. One chair shipped today and should arrive by 10 February.", "Unfortunately, the second chair, in forest green, is out of stock until 24 February. You may wait for it, choose another color that ships immediately, or cancel that item for a full refund.", "Please reply by 9 February. If we do not hear from you, we will hold the order and ship the green chair when it arrives.")],
     "questions": [("Why was the e-mail written?", ["To report a partial delay in an order", "To advertise a new chair", "To request payment", "To confirm a repair visit"], "Một trong hai ghế chưa có hàng."),
                   ("What option is NOT offered to Mr. Bauer?", ["Receiving a store credit", "Waiting for the green chair", "Selecting a different color", "Cancelling for a refund"], "Email không nhắc đến tín dụng mua hàng.", "NOT_EXCEPT"),
                   ("What will happen if Mr. Bauer does not reply?", ["The green chair will be sent when available.", "The whole order will be cancelled.", "Another color will be shipped.", "He will be charged a fee."], "Công ty giữ đơn và giao khi có hàng.")]},
    {"materials": [doc("ARTICLE", ["The Eastfield Farmers' Market will move indoors for the winter, organizers announced Tuesday. From December through March, vendors will gather in the former Bell textile warehouse every Saturday.", "Organizer Hannah Cho said last year's outdoor winter market drew only a handful of sellers. With heating and lighting provided, more than forty have already signed up.", "Admission remains free, although visitors are encouraged to bring a canned food donation for the Eastfield Food Bank."], title="Market Moves Indoors")],
     "questions": [("What is the article mainly about?", ["A change of location for a market", "The closing of a warehouse", "A new food bank manager", "A rise in vegetable prices"], "Chợ chuyển vào trong nhà."),
                   ("What does the article suggest about last winter?", ["Few vendors took part.", "The market was cancelled.", "Admission was charged.", "Heating was provided."], "Chỉ vài người bán tham gia.", "STANDARD"),
                   ("What are visitors encouraged to bring?", ["Canned food", "Warm blankets", "Reusable bags", "Cash only"], "Khuyến khích mang đồ hộp quyên góp.")]},
    {"materials": [doc("MEMO", ["Starting next quarter, all purchase requests over $500 must be entered in the new procurement system. [1]", "Paper forms will no longer be accepted after 31 March. [2] Training sessions will be offered on 12 and 19 March in the second-floor lab. [3]", "Please sign up through the staff portal, as each session is limited to fifteen people. [4]"], header={"from": "Finance Office", "to": "Department Heads", "subject": "Procurement system", "date": "1 March"})],
     "insert_markers": True,
     "questions": [("What will no longer be accepted after 31 March?", ["Paper forms", "Online requests", "Purchases over $500", "Training sign-ups"], "Biểu mẫu giấy bị ngừng."),
                   ("What is indicated about the training sessions?", ["Space is limited.", "They are held online.", "They require a fee.", "They last all week."], "Mỗi buổi tối đa 15 người."),
                   ("In which of the positions marked [1], [2], [3], and [4] does the following sentence best belong? \"Attendance at one of them is strongly recommended.\"", ["[3]", "[1]", "[2]", "[4]"], "'them' chỉ các buổi đào tạo vừa nêu ngay trước vị trí [3].", "INSERTION_POSITION", "Attendance at one of them is strongly recommended.")]},
    {"materials": [chat("ONLINE_CHAT", "Website launch", [("Aiko Mori", "2:03 P.M.", "Where are we with the new site?"), ("Ben Carter", "2:04 P.M.", "The pages are ready, but the payment form still rejects some cards."), ("Sofia Rossi", "2:06 P.M.", "I found the cause. International cards fail because of the postal code field."), ("Aiko Mori", "2:07 P.M.", "Can it be fixed before Friday's launch?"), ("Sofia Rossi", "2:08 P.M.", "By tomorrow afternoon."), ("Ben Carter", "2:09 P.M.", "Then I'll run the full test on Thursday morning."), ("Aiko Mori", "2:10 P.M.", "Good. I'll hold the announcement until Ben gives the go-ahead.")])],
     "questions": [("What are the writers discussing?", ["Preparations for a website launch", "A card promotion", "A hiring decision", "An office network failure"], "Họ bàn việc ra mắt trang mới."),
                   ("What is causing some cards to fail?", ["A postal code field", "An expired contract", "A slow server", "Incorrect prices"], "Ô mã bưu chính làm thẻ quốc tế lỗi."),
                   ("When will Mr. Carter test the site?", ["Thursday morning", "Tomorrow afternoon", "Friday evening", "That same day"], "Anh sẽ kiểm thử sáng thứ Năm."),
                   ("What will Ms. Mori wait for before making an announcement?", ["Mr. Carter's approval", "A customer survey", "A new payment provider", "Ms. Rossi's vacation"], "Cô đợi Ben bật đèn xanh.")]},
    {"materials": [doc("WEB_PAGE", ["Summer evening classes at the Harbor Arts Center begin 5 June. Each course meets once a week for six weeks.", "Watercolor Painting meets on Mondays and Ceramics on Wednesdays. Both are suitable for beginners. Digital Photography meets on Thursdays and requires students to bring their own camera.", "Course fees are $90, or $75 for center members. Materials are included for painting and ceramics. A full refund is available up to one week before the first class."], title="Harbor Arts Center: Summer Classes")],
     "questions": [("How long does each course last?", ["Six weeks", "One week", "Three months", "A single evening"], "Mỗi khóa kéo dài sáu tuần."),
                   ("Which course requires students to bring equipment?", ["Digital Photography", "Watercolor Painting", "Ceramics", "All courses"], "Nhiếp ảnh yêu cầu mang máy ảnh."),
                   ("How much would a center member pay for Ceramics?", ["$75", "$90", "$15", "$60"], "Giá thành viên là 75 đô."),
                   ("What is stated about refunds?", ["They are available until a week before classes start.", "They are never given.", "They apply only to members.", "They exclude painting."], "Hoàn đủ tiền đến một tuần trước buổi đầu.")]},
    {"materials": [doc("ARTICLE", ["When Marcus Lee joined Lumen Packaging as a warehouse assistant nine years ago, he did not expect to run the building one day. This month he was named operations manager.", "Mr. Lee began studying logistics in evening classes during his second year, with tuition paid by the company. He later led the team that reorganized the loading area, cutting average loading time by almost a third.", "His first goal in the new role is to replace the remaining diesel forklifts with electric models by next spring. \"Cleaner air inside the warehouse matters to everyone who works here,\" he said."], title="Staff Spotlight: Marcus Lee")],
     "questions": [("What is the main purpose of the article?", ["To recognize an employee's promotion", "To advertise warehouse jobs", "To announce a company merger", "To explain a safety rule"], "Bài giới thiệu việc thăng chức."),
                   ("What did the company pay for?", ["Evening classes", "A new vehicle", "Housing", "A conference trip"], "Công ty trả học phí lớp tối."),
                   ("What did Mr. Lee's team improve?", ["Loading time", "Product design", "Customer service calls", "Hiring speed"], "Giảm gần một phần ba thời gian bốc hàng."),
                   ("What does Mr. Lee plan to do?", ["Switch to electric forklifts", "Build a second warehouse", "Return to school", "Reduce the number of staff"], "Thay xe nâng dầu bằng xe điện.")]},
    # --- Đôi đoạn: 5 câu ---
    {"materials": [
        doc("ADVERTISEMENT", ["Position: Part-time front desk associate at Cedar Dental Clinic. Hours: weekday afternoons, 1:00 P.M. to 6:00 P.M.", "Requirements: at least one year of customer service experience and comfort with scheduling software. Knowledge of a second language is an advantage.", "Send a résumé to office manager Ruth Okoro by 20 January."], title="Now Hiring"),
        mail("t.nguyen@example.com", "r.okoro@example.com", "Front desk position", "15 January", "Dear Ms. Okoro, I am applying for the front desk position. For the past three years I have worked at a hotel reception, where I handle bookings with scheduling software and often assist guests in Vietnamese and English.", "I attend university classes in the mornings, so your afternoon hours suit me well. I can start on 1 February, after my current contract ends.")],
     "questions": [("What is one requirement for the job?", ["Customer service experience", "A dental degree", "A driver's license", "Weekend availability"], "Cần ít nhất một năm chăm sóc khách hàng."),
                   ("Why do the working hours suit the applicant?", ["The applicant studies in the mornings.", "The applicant lives near the clinic.", "The applicant works nights.", "The applicant cares for family."], "Người nộp đơn học buổi sáng."),
                   ("What advantage mentioned in the advertisement does the applicant have?", ["Ability to use a second language", "A dental certificate", "Management experience", "Accounting training"], "Có hỗ trợ khách bằng tiếng Việt và tiếng Anh, tức biết ngôn ngữ thứ hai."),
                   ("When can the applicant begin?", ["1 February", "15 January", "20 January", "1 March"], "Bắt đầu từ ngày 1/2."),
                   ("Where does the applicant currently work?", ["At a hotel", "At a clinic", "At a university", "At a software company"], "Đang làm lễ tân khách sạn.")]},
    {"materials": [
        table("Maple Hall Rental Rates", ["Package", "Hours", "Price", "Includes"], [["Basic", "4", "$300", "Tables and chairs"], ["Standard", "6", "$420", "Tables, chairs, sound system"], ["Premium", "8", "$600", "Everything in Standard plus kitchen"]]),
        mail("j.mendoza@example.com", "bookings@example.com", "Reservation inquiry", "8 April", "Hello, I would like to rent Maple Hall on 24 May for my parents' anniversary. We expect about sixty guests.", "We will need the hall for six hours and would like to play music and give short speeches. We are hiring a caterer who will bring prepared food, so we do not need to cook. Is a deposit required? Jorge Mendoza")],
     "questions": [("What is the event Mr. Mendoza is planning?", ["An anniversary celebration", "A business seminar", "A wedding", "A school graduation"], "Kỷ niệm ngày cưới của bố mẹ."),
                   ("Which package best meets Mr. Mendoza's needs?", ["Standard", "Basic", "Premium", "None of them"], "Cần 6 giờ, hệ thống âm thanh và không cần bếp."),
                   ("How much will that package cost?", ["$420", "$300", "$600", "$720"], "Gói Standard giá 420 đô."),
                   ("What is indicated about the food?", ["A caterer will bring it already prepared.", "Guests will cook it at the hall.", "The hall will provide it.", "No food will be served."], "Người cung cấp mang đồ đã nấu."),
                   ("What does Mr. Mendoza ask about?", ["A deposit", "Parking", "Decorations", "The number of chairs"], "Ông hỏi có cần đặt cọc không.")]},
    # --- Ba đoạn: 5 câu ---
    {"materials": [
        doc("ANNOUNCEMENT", ["The Greenport Business Forum will be held on 18 September at the Harborside Hotel. Early registration is $50 until 1 September; afterwards the fee is $70.", "The program includes a morning talk on digital marketing and an afternoon panel on hiring. Lunch is provided."], title="Business Forum"),
        table("Registration Record", ["Name", "Company", "Date registered", "Meal"], [["Carla Weiss", "Weiss Florals", "28 August", "Vegetarian"], ["Dev Patel", "Patel Print", "6 September", "Regular"]]),
        mail("c.weiss@example.com", "forum@example.com", "Question about the forum", "10 September", "Hello, I have registered for the forum, but a supplier visit now keeps me away until noon. May I attend only the afternoon part?", "If so, could my colleague Tom take my place in the morning? He is particularly interested in the marketing talk. Thank you, Carla")],
     "questions": [("Where will the forum take place?", ["At a hotel", "At a florist's shop", "At a print studio", "At a city hall"], "Tại khách sạn Harborside."),
                   ("How much did Ms. Weiss most likely pay?", ["$50", "$70", "$20", "$120"], "Cô đăng ký ngày 28/8, trước hạn ưu đãi 1/9."),
                   ("What is suggested about Mr. Patel?", ["He paid the later fee.", "He asked for a vegetarian meal.", "He will speak at the forum.", "He works with Ms. Weiss."], "Đăng ký ngày 6/9 nên chịu phí 70 đô."),
                   ("Which session can Ms. Weiss herself attend?", ["The hiring panel", "The marketing talk", "Both sessions", "Neither session"], "Cô chỉ rảnh sau buổi trưa, tức phiên thảo luận tuyển dụng."),
                   ("Why does Ms. Weiss mention Tom?", ["To ask whether he can attend in her place for part of the day", "To request a second meal", "To recommend him as a speaker", "To cancel his registration"], "Cô muốn Tom dự buổi sáng thay mình.")]},
    {"materials": [
        doc("ADVERTISEMENT", ["Voltline's Travel Kettle boils half a liter in under three minutes and folds to fit in a suitcase. It works on both 110 and 220 volts. Comes with a one-year warranty. Available in red or slate for $29."], title="Voltline Travel Kettle"),
        doc("REVIEW", ["Rating: 3 of 5. I bought the slate kettle for a long trip. It heats quickly and worked fine on different voltages. However, the folding handle became loose after two weeks, which made pouring nervous work. Posted by Ines R., 4 July."], title="Customer Review"),
        mail("support@example.com", "ines.r@example.com", "Re: your review", "6 July", "Dear Ines, we are sorry about the handle. Because your purchase is covered by our warranty, we will send a replacement kettle at no charge.", "There is no need to return the old one. Simply reply with your current mailing address. As a thank-you for your patience, we have also added a $5 credit to your account.")],
     "questions": [("What is a feature of the kettle?", ["It can be folded for travel.", "It runs on batteries.", "It holds two liters.", "It has a glass body."], "Ấm gấp gọn được."),
                   ("What does the reviewer praise?", ["How quickly it heats", "The strength of the handle", "The low price", "The color choice"], "Khen đun nhanh."),
                   ("What problem did the reviewer have?", ["A handle became loose.", "The kettle would not heat.", "It did not fit in a suitcase.", "The wrong color arrived."], "Tay cầm bị lỏng sau hai tuần."),
                   ("Why will Ines receive a replacement for free?", ["The product is still under warranty.", "She bought two kettles.", "The model was discontinued.", "She returned the old kettle."], "Vẫn trong bảo hành một năm."),
                   ("What is Ines asked to do?", ["Provide a mailing address", "Ship back the kettle", "Remove her review", "Pay a delivery fee"], "Chỉ cần trả lời kèm địa chỉ.")]},
    {"materials": [
        mail("m.haddad@example.com", "team@example.com", "Volunteer day", "2 May", "All, our company volunteer day is Friday, 23 May. Please choose one of the three sites below and send your choice to me by 12 May.", "We will meet in the lobby at 8:30 A.M. and travel together. Lunch will be provided."),
        table("Volunteer Sites", ["Site", "Activity", "Places", "Note"], [["Sunrise Garden", "Planting vegetables", "10", "Outdoors"], ["City Food Bank", "Sorting donations", "15", "Lifting required"], ["Elm School", "Painting classrooms", "8", "Old clothes advised"]]),
        chat("TEXT_MESSAGE", "Site choice", [("Nora Kim", "4:20 P.M.", "I want to help on the 23rd, but my doctor told me not to lift anything heavy."), ("Mia Haddad", "4:22 P.M.", "No problem. The garden and the school are both fine for you."), ("Nora Kim", "4:23 P.M.", "I'd rather be indoors."), ("Mia Haddad", "4:25 P.M.", "Then I'll put your name down. Remember what to wear.")])],
     "questions": [("By what date should employees choose a site?", ["12 May", "2 May", "23 May", "30 May"], "Hạn gửi lựa chọn là 12/5."),
                   ("Which site can accept the most volunteers?", ["City Food Bank", "Sunrise Garden", "Elm School", "All accept the same number"], "Ngân hàng thực phẩm có 15 chỗ."),
                   ("Why should Ms. Kim avoid the food bank?", ["The work involves lifting.", "It is outdoors.", "It is already full.", "It is too far away."], "Cô không được nâng đồ nặng."),
                   ("Which site will Ms. Kim most likely join?", ["Elm School", "City Food Bank", "Sunrise Garden", "The company lobby"], "Không nâng nặng và muốn ở trong nhà: trường Elm."),
                   ("What does Ms. Haddad most likely want Ms. Kim to wear?", ["Old clothes", "A safety helmet", "Formal business attire", "A company uniform"], "Ghi chú của trường Elm khuyên mặc đồ cũ.")]},
]
