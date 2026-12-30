# 15/12/2026 — JWT userId cho thao tác rà soát

Đăng nhập và đăng ký cấp JWT phiên 3 với userId từ accounts.user_id (users.id). Tài khoản thiếu liên kết hồ sơ không được đăng nhập. Sau triển khai cần đăng nhập lại vì token cũ bị từ chối. API ghi chú lỗi và duyệt version lấy UUID từ JWT đã xác thực. Quyền ADMIN, username trong sub và kiểm tra thu hồi Redis giữ nguyên. Watchlist vẫn kiểm tra tài khoản đang hoạt động và khóa theo accounts.id. Nếu thay đổi liên kết hồ sơ khi phiên còn hiệu lực, cần thu hồi phiên cũ.

Maven verify ngoại tuyến theo bộ lọc unit-contract của .github/workflows/ci.yml đạt 294 test, bỏ qua 46, không lỗi. MockMvc dùng repository và Redis giả lập, gồm đăng ký, đăng nhập, từ chối USER, nguồn UUID của hai thao tác và kiểm tra không đọc lại tài khoản khi duyệt. Chưa xác minh tích hợp PostgreSQL, Redis thật hoặc triển khai. Không thay đổi schema.

# 13/12/2026 - Admin record lookup

AdminRecordsController exposes 25 fixed GET routes under /api/admin/records, each with its own typed filters. GET /api/admin/console/datasets returns metadata only (one catalog query). Use ingestion_run_id for raw payloads. The generic dataset route was removed. Deploy Java and the Admin path map together. Existing command and job history APIs are unchanged.

RBAC demo: GET /api/admin/records/market-prices?size=500 returns 401 for guests, 403 for USER and 200 for ADMIN in AdminConsoleHttpTests. The former route returns 404 for ADMIN. No access rules changed.
Maven verify (same three exclusions as below) passed 290 tests, skipped 135. JaCoCo reports are generated in target/site/jacoco and uploaded by CI. The separate Admin suite passed 21 tests on isolated PostgreSQL. Admin passed 20 Node tests and three browser suites with intercepted responses, not production data.

# 13/12/2026 — Java deployment on main

Deploy Spring Boot runs on a push to main or a manual dispatch. It calls both CI workflows before the self-hosted deploy job. Pull requests only run tests. Deployments are serialized. Compose builds with APP_BUILD_COMMIT and skips replacement if main has advanced. The health check requires UP and the expected buildCommit, then checks login and the protected commands list. No automatic DB migration.

Local Maven verify passed 288 tests, 135 skipped. Excluded FinancialDataApplicationTests, NewsPipelineIntegrationFlowTests and RealDatabaseNewsFlowVerificationTest. Workflow YAML, dependencies and Bash syntax checked locally. Confirm live rollout against the Actions run and /api/health.

# 12/12/2026 — Java DTO contracts

Ingestion and validation requests and responses now use grouped records. ForecastRequest is nested in ForecastDtos. Market and validation controllers map seven entity types to explicit responses across ten routes. Admin history uses projection factories. AdminJson preserves redaction and credential checks remain enabled. The Hibernate constructor projection of IngestionRunResponse uses the nested class binary name. Preserve existing pagination envelopes, command JSON names and user APIs for compatibility.

Offline Maven suite passed 288 tests, skipped 134. Excluded FinancialDataApplicationTests, NewsPipelineIntegrationFlowTests, RealDatabaseNewsFlowVerificationTest and the separately tested MarketBackfillIsolatedJpaIntegrationTests. The focused run passed 58 tests including 21 Admin tests on isolated PostgreSQL. MarketBackfill initially stopped because the isolated DB lacked financial_statements. After recreating table metadata and unique indexes without business records, the separate market test passed with a mock provider, including rollback and DTO projection checks. Counts overlap across runs. No production rollout verified.

# 12/12/2026 — Dedicated Admin history endpoints

Admin uses GET /api/admin/console/commands and /runs under the same prefix, plus GET /api/admin/validation/{results,data-versions,rules}/history. Each returns HistoryPage (content, totalElements), with explicit filters and page sizes up to 500. The later Admin record lookup change supersedes the old DataBrowser contract. Command SSE refreshes one matching UUID with size=1 on page zero, without counting. Deploy Java before the new Admin build.

Verified 39 Java tests across LayeringRulesTests, AdminConsoleSafetyTests, AdminConsoleHttpTests and AdminCommandIsolatedIntegrationTests, including 21 on isolated PostgreSQL. FE Admin TypeScript and Vite build passed, 18 unit tests and three Chrome suites passed with intercepted APIs. No live providers, production DB or deployment tested. Production query performance remains unmeasured.

# 12/12/2026 — DTO phản hồi Admin Command

Submit, find, cancel, acknowledge và retry trả record CommandResponse trong AdminConsoleDtos, cạnh CommandRequest. Dùng CommandResponse.from(...) theo mẫu DataSourceResponse và CompanyResponse. Đã bỏ @Builder, toResponse và safeJson trong AdminCommandService. AdminConsoleReadService.safe đọc và che dữ liệu JSON. Giữ 16 khóa snake_case. Retry đọc entity gốc để giữ kiểu số và giá trị trong input, giữ PROCESS_RUN khi có sourceRunId. Nếu JSON cần cho retry hỏng, trả 409. Các API lịch sử, SSE và cấu hình bảo mật giữ nguyên.

Kiểm tra lại trên bản sao sạch từ 54ce993 sau khi bỏ builder bằng Maven offline, loại FinancialDataApplicationTests và NewsPipelineIntegrationFlowTests do chưa có PostgreSQL cô lập. 285 test đạt, 135 bỏ qua, 0 lỗi. CommandResponseTests dùng mock repository và transaction manager kiểm tra JSON, dữ liệu retry, chuyển sang PROCESS_RUN và progress hỏng. Chưa kiểm thử DB, provider thật hoặc triển khai.

# 12/12/2026 — Thống nhất Spring Data JPA

Trong repository/jpa có 45 interface kế thừa JpaRepository. Hai repository dự báo và tin kế thừa qua RunAuditRepository (@NoRepositoryBean). Bỏ NativeQueries và các lớp gọi EntityManager trực tiếp. Truy vấn PostgreSQL đặc thù vẫn dùng @Query(nativeQuery = true). Admin dùng truy vấn cố định theo tập dữ liệu, tham số có kiểu và Pageable. Chế độ rowOnly yêu cầu UUID và giữ bộ lọc. Ba lớp xử lý nghiệp vụ nguồn, job, lượt chạy chuyển về service/ingestion. NativeJobGuard giữ transaction khóa riêng và tạm dừng transaction này khi thực thi công việc.

LayeringRulesTests kiểm tra cấu trúc repository. Maven clean test đạt 300, bỏ qua 135. Bản sao cô lập đạt 34 ca về Admin, khóa, health, lịch sử attempts và phân lớp. PostgreSQL EXPLAIN được 90 câu trên cấu trúc bảng tạm cho 23 tập đang có. Hai bảng cũ llm_run_attempts và llm_validation_rounds không có trong schema đối chiếu. Chưa đo hiệu năng dữ liệu lớn.

Trong quá trình chuyển đổi, các bộ riêng với schema cô lập và Gemini giả lập đạt 53 dự báo, 21 phân tích tin và 5 khôi phục tin. Bỏ qua LIVE_P06. Log test có cảnh báo scheduler khi mock Redis chưa sẵn sàng và worker không có bảng admin_commands trong schema AI. Chưa nghiệm thu scheduler trên production.

# 12/12/2026 — Tinh gọn đăng nhập

POST /api/auth/login và /register trả thêm user theo định dạng của GET /api/auth/me. Đã bỏ GET /api/admin/console/session và DTO trùng. Giữ kiểm tra JWT, quyền ADMIN và thu hồi token qua Redis. Triển khai FE 17e35d4 trước Java để FE cũ không gọi endpoint đã gỡ. FE mới dùng /me khi khôi phục phiên User hoặc nhận phản hồi chỉ có token từ backend cũ.

Maven đạt 299 bài, bỏ qua 134. FE Admin 18 và User 21 bài đạt, cả hai build được. Chrome Admin với API giả lập kiểm tra từ chối tài khoản User, đăng nhập Admin không gọi /me, đăng xuất. Chưa xác nhận production.

# 12/12/2026 — Ngôn ngữ thông báo API

Java dùng tiếng Anh cho thông báo hệ thống mới và cố định locale khi kiểm tra đầu vào. ApiError giữ category, message, runId, upstreamStatus và thêm code, field. Lỗi trường có mã MISSING_PARAMETER, INVALID_PARAMETER hoặc INVALID_FIELD. Các lỗi còn lại mặc định dùng category làm code. Đã đồng bộ OpenAPI và snapshot. FE Admin và User dùng apps/shared/apiMessages.ts để hiển thị tiếng Việt. Lịch sử Admin giữ chẩn đoán chưa có bản dịch. Không sửa DB cũ, nội dung nguồn, tên công ty hay prompt.

Maven test đạt 299, bỏ qua 134. FE Admin 18 và User 21 bài đạt, cả hai qua TypeScript và Vite build local. Có dùng mock HTTP, chưa chạy kiểm thử tích hợp PostgreSQL riêng, nguồn thật hay production cho đợt này.

# 12/12/2026 — Khai báo tham số truy vấn HTTP

Hai API tra cứu Admin và external-financial-data/fetch khai báo từng @RequestParam. Tên lạ hoặc trùng trả HTTP 400 trên hai tuyến này. Admin truyền DatasetFilters tới service và repository, giữ 26 bộ lọc, page/size và rowOnly. API fetch kiểm tra tùy chọn theo operation. RAW_PROXY qua HTTP chỉ nhận các khóa khai báo trong ExternalOperation.queryOptions(). Cần đối chiếu các client proxy tùy chỉnh trước khi triển khai. Cấu hình JSON của job nội bộ vẫn hỗ trợ tham số nhà cung cấp.

Maven test đạt 299 bài, bỏ qua 134. MockMvc dùng service và cổng Python giả lập. Đã đối chiếu 26 tên bộ lọc giữa controller, danh mục và repository. Chưa chạy lại bộ Admin PostgreSQL cô lập hoặc gọi Python thật trong đợt này, chưa triển khai.

# 12/12/2026 — Thành phần chỉ số và thẻ vĩ mô User

API thành phần chỉ số chấp nhận 1–500 bản ghi. FE yêu cầu 500, đọc tiếp khi còn thành phần và chỉ dùng rổ ngoài khi hệ thống không có kết quả. Danh mục vĩ mô trả thêm trend cho từng chuỗi trên trang bằng một truy vấn dùng chung. Mỗi thẻ dùng tối đa 120 điểm có giá trị trong 10 năm, lấy mới nhất từ phiên bản ACTIVATED rồi xếp theo thời gian tăng dần. FE chỉ tải lịch sử của chuỗi được chọn khi vùng chi tiết hiện trên màn hình. Luồng cuộn Local AI giữ nguyên.

30 bài User Java đạt gồm 18 ca PostgreSQL cô lập. FE build và 21 bài test đạt. Chrome với API giả lập xác nhận 12 thẻ dùng chung một request, một request chi tiết sau khi cuộn, rổ 30 và 501 thành phần lần lượt dùng một và hai request. Chưa đo trên production. Cần cập nhật Java trước FE để hỗ trợ trend và kích thước trang mới.

# 12/12/2026 — Một yêu cầu cho mỗi trang Admin

Admin gửi nguyên page và size cho tra cứu, lịch sử và bảng thị trường. Trang 1 tương ứng page=0. API console đã nhận 500 dòng. Bốn API đọc thị trường tăng giới hạn từ 100 lên 500 để tránh mất dòng khi chuyển trang. Cần đưa Java lên trước hoặc cùng FE.

AdminDataRoutesTests đạt với service giả lập. FE build, 15 unit test và kiểm thử Chrome với API giả lập đạt. Với 501 dòng, mỗi trang chỉ gọi một lần, SSE đọc lại một dòng. Chưa đo trên production.

# 12/12/2026 — Khai báo truy vấn User bằng @Query

Bốn interface JpaRepository của User khai báo 46 phương thức bằng @Query trên entity. Service kiểm tra và truyền tham số, chọn cách sắp xếp và phân trang. Đã bỏ UserReadOperations và UserReadOperationsImpl. Lịch sử giá dùng Slice và chỉ đếm khi cần xác định tổng. Không đổi schema.

28 bài User*Tests đạt, trong đó 16 ca trên schema PostgreSQL cô lập. Đã kiểm tra bộ lọc trống, phân trang, số dòng, thời gian và phạm vi dữ liệu được hiển thị. Chưa đo tải thực tế hoặc triển khai thủ công.

# 12/12/2026 — Truy vấn User qua Spring Data JPA

Bốn repository tài chính, thị trường, tin tức và chứng khoán kế thừa JpaRepository theo khóa của entity. UserReadOperations dùng chung phần phân trang và ánh xạ kết quả. Truy vấn động dùng Hibernate HQL trên entity, bao gồm truy vấn chỉ số mới nhất và hàm JSON của PostgreSQL. Ba entity chỉ đọc ánh xạ bảng hiện hữu. Không cần migration.

Đã chạy 27 bài User*Tests đạt, gồm 15 ca trên schema PostgreSQL cô lập với Spring tự đăng ký bốn repository. Chưa đo hiệu năng production. Các phần ngoài User như Admin và NativeQueries vẫn có SQL riêng.

# 12/12/2026 — Giảm lượt đọc giá trên trang User

Lịch sử giá cổ phiếu và chỉ số vẫn trả tổng chính xác. Repository đọc thêm một dòng để nhận diện trang cuối và chỉ chạy COUNT khi kết quả chưa đủ để suy ra tổng. Các trang rỗng sau trang đầu vẫn đếm để giữ đúng hợp đồng phân trang.

FE User lấy 50 dòng mỗi trang ở bảng lịch sử giá cổ phiếu. Lịch sử chỉ số tải khi mở hoặc dùng dữ liệu lưu làm nguồn dự phòng. Bảng trực tiếp trên 60 mã tải khi mở hoặc bấm Cập nhật, tối đa hai request VPS đồng thời. Bảng nhỏ tiếp tục cập nhật trong phiên.

Đã kiểm 19 ca Java về API User và dữ liệu trong schema PostgreSQL cô lập. FE build và 21 bài test đạt. Chrome giả lập rổ 150 mã xác nhận tải ban đầu, tải theo nút, không gọi lại định kỳ và chỉ tải lịch sử chỉ số khi mở.

# 12/12/2026 — Cập nhật tác vụ Admin theo sự kiện và giới hạn truy vấn

Frontend Admin và User đã bỏ tải định kỳ từ các API Java. Tùy chọn 500 bản ghi của lịch sử Admin tải các phần 100 dòng nối tiếp. Nguồn giá trực tiếp từ bên ngoài vẫn cập nhật theo lịch riêng.

Spring MVC mở luồng SSE cho Admin đã xác thực. Sự kiện gửi ID sau khi Java ghi tiến độ hoặc trạng thái lệnh. Lịch sử đang mở dùng API danh sách với rowOnly, ID và bộ lọc hiện tại. SQL chỉ chọn các cột hiển thị và ID của dòng. Frontend trộn các trường mới vào dòng đã tải. Mở trang và tải lại vẫn đọc đầy đủ trang theo bộ lọc. Dòng rời bộ lọc được bỏ khỏi danh sách. Thay đổi ngoài trang, lỗi đọc từng dòng và kết nối SSE vừa nối lại được báo để Admin chủ động đồng bộ trang. Chi tiết đang mở tải đúng tác vụ vừa đổi. Sự kiện giữ trong tiến trình Java hiện tại và chưa có phát lại hoặc đồng bộ qua nhiều instance.

PostgreSQL hủy câu lệnh chạy quá 15 giây trên kết nối ứng dụng. API trả HTTP 503 với mã DB_TIMEOUT để người dùng thử lại. Giới hạn áp dụng cho mỗi câu SQL và độc lập với thời gian chờ lấy kết nối. Kiểm thử đọc trên PostgreSQL xác nhận câu lệnh bị hủy và có thể chạy truy vấn tiếp theo trên cùng kết nối. Kiểm thử Java xác nhận định dạng sự kiện SSE và mã lỗi API. Maven verify theo cấu hình CI có 277 bài qua, 126 bài bỏ qua theo điều kiện. Sau khi thêm phản hồi rút gọn, 34 ca Java liên quan đạt, gồm đọc đúng một dòng trong schema PostgreSQL cô lập. FE User và Admin đã build và đạt lần lượt 21 và 15 bài kiểm thử. Chrome với API giả lập xác nhận một sự kiện làm mới đúng một dòng của trang 500 bản ghi mà không gọi lại các phần của danh sách.

Triển khai Java qua workflow Deploy Spring Boot từ main. Kiểm thử trình duyệt dùng API giả lập. Việc truyền sự kiện qua proxy production cần xác nhận riêng.

# 12/12/2026 — Hoàn tất thay các đường gọi JDBC trực tiếp trong mã chạy

- Đã chuyển 13 repository còn lại. Các truy vấn theo entity dùng JpaRepository và giữ khóa chính theo schema. Các truy vấn động của API User và thao tác nhiều bảng của lưu lượt LLM, forecast và khôi phục tin dùng EntityManager và SQL native bên trong repository. Đã gỡ khai báo trực tiếp starter JDBC. Driver PostgreSQL và thư viện JDBC bắc cầu của Hibernate vẫn là phụ thuộc runtime.
- Truy vấn kiểm tra kết nối chạy qua EntityManager. Khóa cùng khóa PostgreSQL của từng job được giữ trên transaction riêng của JPA trong suốt lượt chạy. Kiểm thử hai worker độc lập xác nhận từ chối chạy chồng và nhả khóa sau lỗi.
- Đã chạy PostgreSQL cô lập với 13 ca đọc User, 6 ca chỉ số tài chính, 18 ca Admin, 4 ca ghi attempts đồng thời, 5 ca vĩ mô, 1 ca ghi giá lớn, 21 ca phân tích tin và 5 ca khôi phục tin. Hai bộ tin dùng Gemini giả lập và mẫu bài có nội dung hợp lệ. Bộ dự báo đạt 53 ca, bỏ qua một ca gọi Python thật theo điều kiện. Maven verify theo cấu hình CI đạt 273 bài, bỏ qua 126 theo điều kiện. Kiểm thử API user giữ số thập phân chính xác, lọc, phân trang và không lộ thông tin nguồn.
- Các bài kiểm thử và script DB độc lập có thể dùng JDBC để thiết lập schema, kiểm tra dữ liệu thực và chạy migration. Những mã này không thuộc lớp truy cập dữ liệu của ứng dụng Spring Boot.
- Chưa triển khai. Chưa đo lại thời gian ghi các lô lớn sau khi đổi cách ghi.

# 12/12/2026 — Chuyển repository nghiệp vụ sang JPA (đang thực hiện)

- Đã chuyển ghi giá theo lô sang MarketPriceJpaRepository và entity hiện có. Khóa theo mã, thứ tự chọn nguồn canonical và ba lý do bỏ qua được giữ trong luồng hiện tại. Khóa chính giá hiện là BIGSERIAL/IDENTITY. Hibernate có thể phát từng INSERT khi cần lấy ID, nên hiệu năng của JDBC batch cũ chưa được nghiệm thu lại.
- Đã chuyển danh mục luật và audit LLM sang hai JpaRepository validation. Entity tự phát UUID cho audit. Truy vấn danh mục giữ JSONB do PostgreSQL xuất để giữ dấu vân tay chính sách. Audit theo lượt chạy và vòng kiểm tra được xác nhận trên schema PostgreSQL cô lập.
- Đã chuyển bảng chuỗi chỉ số và bảng quan sát vĩ mô sang entity dùng khóa UUID và BIGSERIAL tương ứng. Giữ khóa nguồn và khóa bản ghi trước khi ghi, hiệu đính hoặc bỏ qua dữ liệu cũ.
- Đã chuyển quản lý phiên bản prompt sang entity UUID và PromptTemplateJpaRepository. Các lệnh native giữ thao tác khóa theo mã tác vụ, chặn phiên bản trùng và đổi prompt đang bật. Chuẩn bị ngữ cảnh tin LLM đọc NewsArticleEntity theo UUID, kết quả liên kết công ty dùng projection. Hai ca PostgreSQL cô lập đạt, gồm giữ schema khi tạo và bật phiên bản prompt, cùng đọc ngữ cảnh tin rồi ghi/truy lại audit JPA theo vòng và lượt.
- Maven verify theo cấu hình CI sau chuyển prompt và đọc tin đạt 273 bài, bỏ qua 126. Trên schema PostgreSQL cô lập, năm ca vĩ mô, một ca giá lớn và bốn ca lưu attempts LLM đạt. Bộ NEWS LLM đầy đủ còn lỗi fixture/luồng đầu-cuối sau khi seed prompt thử. Chỉ xác nhận riêng ca ghi và truy lại audit JPA có UUID và snapshot JSON. Chưa xác nhận các chức năng LLM đầu-cuối.
- Còn 13 lớp thuộc repository JDBC, gồm API đọc user, khôi phục tin, forecast, lưu lượt LLM, tài chính, dữ liệu bổ trợ và chất lượng huấn luyện. Còn thao tác JDBC trực tiếp ở health probe và khóa cấp phiên. Cần đối chiếu kết quả từng bộ lọc, quyền, khoá và vòng đời phiên bản trước khi xoá các repository đó. Thay đổi mới ở local.

# 09/12/2026 — Phân trang công khai và nhập danh sách theo dõi

API phân trang trả HTTP 400 với mã `VALIDATION` khi số trang, kích thước hoặc offset vượt giới hạn. Các thao tác ghi danh sách theo dõi được tuần tự hóa theo tài khoản. Khi nhập lại danh sách, PostgreSQL xóa các dòng cũ trước khi ghi các dòng mới trong cùng giao dịch. API từ chối payload thiếu `items`, giá trị null và phần tử null. Danh sách rỗng vẫn là yêu cầu xóa hết.

Maven verify đạt 274 bài, bỏ qua 37 theo điều kiện CI. Kiểm tra HTTP chỉ đọc qua Tailscale xác nhận các biên phân trang cho cổ phiếu, doanh nghiệp và tin tức. PostgreSQL và Redis cô lập qua 36 ca tài khoản và danh sách theo dõi, gồm nhập lại mã đang có, khử trùng và kiểm tra phiên. Hai yêu cầu nhập đồng thời đều hoàn tất, danh sách cuối khớp trọn vẹn một lần nhập.

# 02/12/2026 — Quản lý dự báo đang hiển thị

Admin → Vận hành AI → Local AI → Hiển thị cho người dùng đọc danh sách phân trang từ PostgreSQL, gồm cả dự báo đã ẩn. Admin chọn dự báo theo phiên bản và mã để đăng lần đầu. Ẩn và bật lại dùng bản đã lưu theo mã, sàn và phiên bản. Nút dừng ở chi tiết lượt huấn luyện gửi yêu cầu đến worker. API nguồn dữ liệu và worker Local AI giữ hai container riêng.

Kiểm thử Java theo cấu hình CI với 274 bài đạt và 124 bài bỏ qua. Trong schema PostgreSQL cô lập, bài kiểm thử dùng kết quả VNM để kiểm tra đăng, phân trang, ẩn và bật lại. Chrome kiểm tra các thao tác Admin với API giả lập. Các bài thử không thay đổi trạng thái hiển thị trên production.

# 02/12/2026 — Local AI trên Admin

Java chuyển yêu cầu huấn luyện thủ công từ Admin sang `/api/market-suite/train`. Cấu hình lịch nhận `canonical` hoặc `monthly`. Trang huấn luyện và trang dự báo đọc hai lịch sử phân trang riêng trong dịch vụ Python. Lịch sử gọi dự báo lọc được theo mã. Các lệnh bật gói và hiển thị dự báo cho user vẫn do Admin thực hiện.

Kiểm thử trên máy: Maven verify theo cấu hình CI, 272 bài đạt và 125 bài bỏ qua. Chrome dùng API giả lập để kiểm tra chọn lượt train, đánh giá, dự báo theo mã và bật/ẩn kết quả. Pipeline Python đã train bằng snapshot PostgreSQL chỉ đọc đến quý III/2026, đóng gói 9 tác vụ, dự báo FPT và ghi lịch sử trong SQLite thử nghiệm. Gói thử được lưu tạm. Cần triển khai đồng bộ Python, Java và FE để sử dụng các API mới.

# 01/12/2026 — Hiển thị kết quả nghiên cứu Local AI theo từng mã

Admin chọn phiên bản, tra mã rồi bật hoặc ẩn kết quả của riêng mã và phiên bản đó. Java lấy dự báo qua adapter Local AI, kiểm tra mã, kỳ, đơn vị và lưu các chỉ tiêu được phép hiển thị. API GET `/api/v1/securities/{symbol}/local-ai-forecasts` đọc bản đã bật theo mã và sàn, hỗ trợ page/size. Train, kích hoạt gói và hiển thị dự báo là các thao tác độc lập. FE ghi rõ “Nghiên cứu”.

Migration `V20261201_01__local_ai_public_forecasts.sql` đã chạy trên PostgreSQL ngày 01/12, bảng ban đầu trống. Đã thử kết quả VNM thật với 9 chỉ tiêu trong schema rollback: bật hai lần, phân trang nhiều bản, ẩn và bật lại. Maven verify theo danh sách CI có 273 bài đạt và 124 bài bỏ qua. Luồng Chrome bật/ẩn của Admin được kiểm với API giả lập. Việc hiển thị trên production do Admin chọn từng bản.

# 30/11/2026 — Bật tắt từng nhóm lịch từ Admin

- `GET /api/admin/console/runtime` trả trạng thái và chu kỳ từng scheduler. `PATCH /api/admin/console/runtime/schedulers/{name}` nhận `{"enabled":true}` hoặc `false` và yêu cầu vai trò Admin. Redis giữ cấu hình đã đổi qua lần khởi động lại Java. Nếu chưa có giá trị trong Redis, dùng mặc định của server. Nếu scheduler không đọc được Redis, bỏ qua lượt đó.
- Các công tắc thay đổi quyết định ở lượt quét kế tiếp. Lượt đang chạy vẫn hoàn tất. Chu kỳ mặc định tính từ lúc lượt trước kết thúc: lấy dữ liệu, vĩ mô, validation 60 giây, phân tích và khôi phục tin 5 phút, đồng bộ job theo mã 24 giờ.
- Bộ lấy dữ liệu chung xét job active, có cron đến hạn và phù hợp danh sách cho phép nếu có. Các job vĩ mô chỉ do bộ chạy vĩ mô tự khởi động. Chạy thủ công, cron, trạng thái riêng, khóa và chính sách retry của từng job giữ nguyên. Worker xử lý lệnh Admin vẫn theo cấu hình server.
- Thay đổi không cần migration. Triển khai Java mới để FE hiện nút bấm. FE vẫn hiển thị trạng thái khi kết nối Java cũ.
- Maven verify đạt 266 bài và bỏ qua 36 bài theo điều kiện. Các ca mới kiểm tra quyền Admin, đọc/ghi trạng thái qua Redis giả lập và việc quét job đúng nhóm. FE build, 15 bài kiểm thử và ba bộ Chrome đạt với API giả lập. Chưa đổi công tắc trên production.

# 29/11/2026 — Java gọi Python qua mạng Docker

- Trên Linux, khai báo các biến tích hợp Python trong `/home/mai-van-nam/app-config/.env` của Java. Python phải chạy với cùng token trong `.env` của repo Python. Workflow truyền file này cho Compose để đọc tên mạng, đồng thời Compose nạp file vào container Java. Không đưa token lên GitHub.

  ```dotenv
  PYTHON_SERVICE_URL=http://financial-data-python:8000
  PYTHON_SERVICE_TOKEN=<chuoi-64-ky-tu>
  PYTHON_SERVICE_NETWORK=financial-data-python_default
  PYTHON_SERVICE_CONNECT_TIMEOUT=5s
  PYTHON_SERVICE_READ_TIMEOUT=45s
  ```

- URL, token và tên mạng là bắt buộc khi chạy Docker Compose. Hai timeout có mặc định như trên. Nếu Python dùng tên Compose project khác, dùng tên mạng thực tế. Khởi động Python trước. Nếu chạy Compose Java thủ công, thêm `--env-file /home/mai-van-nam/app-config/.env` như workflow.
- Khi chạy Java trực tiếp trên máy phát triển, địa chỉ mặc định là `http://127.0.0.1:8000` và có thể cấu hình qua cùng biến.
- Workflow `Deploy Spring Boot` chạy thủ công. Sau khi triển khai, kiểm tra `http://financial-data-python:8000/api/v1/health` từ container `springboot-app` và xác nhận một request lấy dữ liệu từ backend Java.
- Build và bộ kiểm thử theo cấu hình CI đạt. Bài kiểm thử HTTP local xác nhận Java dùng URL cấu hình và gửi đúng Bearer token thử. Hai file Compose đã được kiểm tra cấu trúc. Kết nối qua mạng Docker trên máy Linux chưa được nghiệm thu.

# 28/11/2026 — Mốc đầu vào dự báo lưu tại bảng BCTC

- Migration `V20261128_02__statement_forecast_availability.sql` thêm `forecast_available_at` và `forecast_availability_source` vào `financial_statements`. Áp dụng migration trước khi chạy bản Java mới trên mỗi DB.
- PostgreSQL điền mốc khi build ghi BCTC và khi nguồn ngày thay đổi. Ưu tiên `published_at`. Khi thiếu, dùng `created_at` nếu cách cuối kỳ tối đa 90 ngày theo giờ Việt Nam, còn lại dùng ngày cuối kỳ. Java đọc mốc đã lưu để lọc theo ngày chốt. Chế độ nghiêm ngặt vẫn yêu cầu ngày công bố và kiểm tra thời điểm nhập như trước.
- Migration đã áp dụng trên DB nghiệp vụ. Kiểm tra sau commit xác nhận đủ mốc cho 17.736 dòng, gồm 252 mốc ngày nhập và 17.484 mốc cuối kỳ. Đối chiếu dấu vân tay toàn bộ các trường có sẵn xác nhận các giá trị cũ giữ nguyên. Lần chạy lặp trên bản sao không ghi lại dòng nào.
- Ba ca tích hợp PostgreSQL cô lập đạt: ranh giới ngày 90/91, ghi ngày công bố có bằng chứng và đọc mốc trong đầu vào dự báo, gọi Python đang chạy để lấy bảng cân đối FPT quý 3/2026 từ VNDirect (HTTP 200), qua sáu luật validation, tạo version và build thành công. Ca kiểm tra đầu vào dựng context, không gọi Gemini. Bộ kiểm thử theo CI có 263 ca đạt và 36 ca bỏ qua theo điều kiện.
- `published_at` còn trống trên 17.736 dòng do chưa có ngày công bố đã đối chiếu. View huấn luyện và code Local AI giữ nguyên. Java chưa triển khai lên server.

# 28/11/2026 — Bỏ mã truy vết khỏi kết quả AI công khai

- API kịch bản tài chính và phân tích tin bỏ ID kết quả, ID chứng khoán trong kịch bản và các trường ID lồng trong JSON AI. Tham chiếu UUID hoặc mã nguồn như `FSI:`, `PRICE:`, `METRIC:`, `MACRO:` trong văn bản được thay bằng mô tả chung. Số thập phân vẫn trả dưới dạng chuỗi.
- Bộ kiểm tra nguồn, attempts, kết quả validation và mã truy vết Admin tiếp tục dùng dữ liệu đã lưu. Không cần migration. FE User cũng lọc tham chiếu từ phản hồi của các bản Java cũ.
- FE User nhóm theo từng chỉ tiêu, đặt ba giá trị cạnh nhau trên màn hình rộng và xuống hàng trên điện thoại. Lý giải mở riêng bên dưới từng giá trị.
- Build User và 21 bài kiểm thử FE đạt. Chín bài kiểm thử Java của API User đạt, gồm dữ liệu mẫu chứa UUID và mã nguồn trong lý giải, và kiểm tra số lớn giữ nguyên.

# 28/11/2026 — Dữ liệu đã ghi và hiển thị kịch bản

- Chi tiết lượt LLM trả kết quả đã ghi trong `llm_results` theo `llm_run_id`, kể cả bản lịch sử. Lượt khôi phục chỉ đính kèm bài viết khi metadata của bài còn trỏ về đúng lượt đã duyệt. Danh sách lệnh AI lọc theo tác vụ, trạng thái và nội dung tìm kiếm. Không cần migration.
- Admin hiển thị đầu vào và lần gọi, kết quả kiểm tra, dữ liệu đã ghi. Danh sách LLM và bảng Admin dùng chung có vùng cuộn, tiêu đề bảng cố định và tên dòng mở chi tiết. Link từ tác vụ nền AI trỏ về chi tiết LLM.
- Đối chiếu PostgreSQL chỉ đọc cho FPT xác nhận `forecasts` và `calculated_values` có đủ sáu chỉ tiêu ở kết quả hiện hành mới nhất. FE User đọc đúng hai trường, trình bày từng cảnh báo và dùng kỳ từ API. `targetScope` ở dữ liệu hiện hành là tập chỉ tiêu, không phải phạm vi hợp nhất/riêng lẻ.
- Đã qua hai ca PostgreSQL cô lập về lịch sử và bản ghi đầu ra, ba bộ kiểm thử giao diện Admin với API giả lập, build Admin/User và 20 bài kiểm thử User. Chưa gọi lại Gemini.

# 28/11/2026 — Lịch sử vận hành LLM

- `GET /api/admin/llm/runs` phân trang lượt mô hình, lọc theo tác vụ, trạng thái và tìm theo mã, tiêu đề hoặc ID. Chi tiết dùng API lượt chạy có sẵn, gồm attempts và validation. `GET /api/admin/console/commands/ai` liệt kê lệnh AI, kể cả preview và lệnh dừng trước khi tạo lượt mô hình. Hai API yêu cầu quyền Admin và dùng schema sẵn có.
- `FORECAST_RETRY` đọc lại yêu cầu của lượt dự báo thất bại hoặc bị từ chối, đi qua hàng đợi, khóa và kiểm tra thông thường. Kiểm tra lại phản hồi dùng validation của lượt cũ. Preview đủ điều kiện có thể mở lại biểu mẫu để xác nhận chạy.
- Kiểm tra chỉ đọc trên DB nghiệp vụ xác nhận preview dự báo gần nhất có `eligible=true` và không có `runId`. Bộ kiểm thử Java chuẩn CI và ca PostgreSQL cô lập kiểm tra lịch sử, phân trang, đếm attempts và điều kiện chạy lại. Ca UI dùng API giả lập. Chưa gửi yêu cầu mới tới Gemini.

# 28/11/2026 — Thông báo khi gọi lại build đã hoàn tất

- Giữ HTTP 400 và khóa job hiện có. Khi chọn đúng domain và version đã `ACTIVATED`, API báo “Phiên bản này đã được ghi vào bảng đích.” trước khi tạo lượt build mới. Các version sai domain hoặc chưa sẵn sàng vẫn bị từ chối.
- 26 bài kiểm thử Java liên quan đã đạt. Chạy HTTP trên Java local với cấu hình job sao từ danh mục hiện có, nguồn Python Vercel thật và PostgreSQL trong schema cô lập. Redis dùng mock cho bài tích hợp này.
- `VNSTOCK_FPT_OHLCV_DAILY` qua validation (6 đạt, 0 lỗi) và `MARKET_PRICE_BUILD` ghi 4 dòng canonical, tất cả có `currency=VND` và `price_unit=VND_PER_SHARE` trong `market_prices`.
- `VNDIRECT_FPT_BALANCE_SHEET_WEEKLY` qua validation (6 đạt, 0 lỗi) và `FINANCIAL_STATEMENT_BUILD` ghi 81 báo cáo canonical, khớp đủ 81 kỳ nguồn từ 30/09/2006 tới 30/09/2026, với `currency=VND` và `unit_scale=1`.
- Cả hai ca gọi lại cùng version đều trả 400 với thông báo mới. Kiểm tra DB xác nhận không tăng số lượt build, số dòng giá hoặc revision BCTC. Ca này dừng ở bảng đích, chưa chạy dự báo LLM hay triển khai Java lên server.

# 28/11/2026 — Ngày đầu vào dự báo và đơn vị giá

- Python trả metadata theo kỳ với period_end và published_at nếu nguồn cung cấp. Java giữ nguyên ngày công bố thật. Khi dựng bối cảnh từ các BCTC hiện có, mốc dùng là published_at, hoặc created_at cho kỳ kết thúc trong vòng 90 ngày tính tới ngày nhập, hoặc ngày cuối kỳ cho báo cáo cũ. Snapshot lưu forecastAvailabilitySource.
- financial.forecast.statement.recent-days mặc định 90. Bật financial.forecast.statement.strict-publication để yêu cầu ngày công bố và giữ giới hạn thời điểm nhập báo cáo/chỉ tiêu. Chế độ mặc định không phải dữ liệu kiểm thử tại thời điểm lịch sử đã xác minh.
- Java xác minh đơn vị từ normalization.price_unit, hỗ trợ payload cũ có price_unit ở cấp ngoài và từ chối giá trị mâu thuẫn. Migration V20261128_01 thêm currency và price_unit nullable vào market_prices. Chạy migration trên DB đích trước khi triển khai. Builder ghi đơn vị đã xác định cho lượt ghi mới. Migration không suy đoán đơn vị cho dữ liệu cũ.
- Maven verify theo cấu hình CI và kiểm thử SQL PostgreSQL cô lập đã đạt. Chưa chạy migration trên DB dùng chung hay triển khai Java.

# 22/11/2026 — Thu hồi JWT trong Redis

- Đăng nhập vẫn dùng tài khoản PostgreSQL và cấp JWT mới 24 giờ. Đăng xuất chỉ ghi ID đã thu hồi vào Redis với thời hạn bằng phần hiệu lực còn lại của JWT. Redis tự xóa khóa. API bảo vệ trả 503 nếu không thể kiểm tra Redis.
- Local chạy Redis qua docker-compose.redis.yml ở 127.0.0.1:6380. Compose production có dịch vụ Redis nội bộ, dùng volume và nhật ký bền qua lần khởi động lại. Có thể dùng Redis sẵn có bằng cấu hình kết nối Spring. Redis dùng cho phiên cần giữ khóa tới khi hết hạn.
- Phiên cấp trước lần triển khai này cần đăng nhập lại một lần. Việc kiểm tra phiên bản JWT loại cả token từng được thu hồi ở PostgreSQL. Migration thu hồi cũ đã bỏ khỏi source. Bảng đã tồn tại trên DB dùng chung có thể dọn riêng. Bản này không ghi thêm vào bảng đó.
- Bộ kiểm thử Backend tests có Redis cô lập để kiểm tra hai dịch vụ đọc chung dữ liệu thu hồi và Redis tự xóa khóa. Kiểm thử Spring MVC kiểm tra login/logout, token mới và Redis lỗi. Chưa triển khai bản Redis lên production.

# 22/11/2026 — JWT 24 giờ và thu hồi phiên khi đăng xuất

- Mỗi lần đăng nhập thành công cấp JWT có ID riêng, hiệu lực 24 giờ. POST /api/auth/logout dùng JWT hiện tại và trả 204 sau khi ghi ID đã thu hồi vào PostgreSQL. API bảo vệ từ chối token đã thu hồi. FE Admin và Swagger gọi cùng API khi đăng xuất.
- Bảng thu hồi chỉ giữ ID và hạn dùng. Các dòng đã hết hạn được dọn khi đăng xuất. Phải áp dụng bản SQL lịch sử V20261122_05 trên DB đích trước khi triển khai Java.
- Java verify theo cấu hình CI đạt 261 bài, 121 bài theo điều kiện bị bỏ qua. Chạy riêng 37 bài xác thực và Admin, gồm PostgreSQL loopback với schema cô lập. Đã kiểm tra JWT cũ bị từ chối sau logout, đăng nhập lại cấp token mới, lưu thu hồi qua lần tạo lại dịch vụ và lỗi kho thu hồi trả HTTP 503. FE Admin build, 15 bài đơn vị và ba bộ Chromium dùng fixture đều đạt. Swagger đã được kiểm tra sự kiện gửi logout với phản hồi giả lập. Chưa áp dụng migration hay triển khai backend lên production.

# 22/11/2026 — Hợp nhất nhánh vá PDF

- PR #21 hợp nhất lịch sử nhánh vá PDF. Bản code hợp nhất giữ Spring Security và JWT, API kiểm tra dữ liệu thiếu `/api/admin/financial-data/gaps` và cấu hình deploy của `main`.
- Migration `V20261122_04` đã áp dụng trong đợt gỡ PDF bên dưới. Workflow trên `main` tiếp tục chạy thủ công. Bản Linux hiện được ghi nhận ở đợt gỡ PDF.

# 22/11/2026 — Gỡ kho bằng chứng PDF

- Bỏ API `disclosures`, `bindings` và `reconciliation` dưới `/api/admin/financial-data` cùng các màn quản trị tương ứng. `status`, `coverage`, `gaps`, rà soát dữ liệu cũ và tính lại chỉ số sử dụng dữ liệu tài chính hiện có. Admin tiếp tục duyệt chênh lệch nguồn qua **Tác vụ & lịch sử → Validation & version → Phiên bản dữ liệu**. Version chờ duyệt nằm trong `data_versions` và cảnh báo nằm trong `validation_results`.
- Migration thủ công `V20261122_04` xóa đúng 5 bảng bằng chứng và 2 view PDF. Chạy trên PostgreSQL tạm dựng từ định nghĩa schema dùng chung. Chạy hai lần thành công. Khi có view khác tham chiếu dữ liệu PDF, migration từ chối và hoàn tác cả giao dịch. Cần xác nhận API và FE đã ngừng gọi PDF trước khi áp dụng vào DB dùng chung.
- Bản sao 819 bản ghi PDF và 2 view đã được kiểm tra bằng `pg_restore`, lưu cục bộ trong thư mục bị Git bỏ qua `docs/db-backups/`. Các bảng raw/canonical, view dùng cho dữ liệu huấn luyện chung và repo Local AI độc lập nằm ngoài phạm vi migration. Script nghiên cứu cũ nào đọc trực tiếp bảng PDF cần dùng bản sao nếu chạy lại lịch sử.

- Đã merge Java PR #20 và FE PR #7. Build Java của PR có 259 test đạt và 120 test theo điều kiện bị bỏ qua. Bản vá production có 12 test đạt và smoke HTTP qua PostgreSQL tạm. Admin có 15 test đơn vị và 3 bộ kiểm thử trình duyệt dùng fixture.
- Linux đang chạy bản vá `2f2bce0` từ `4ea75d1` để giữ các API Local AI vốn đang phục vụ. Workflow deploy #44984832721 đạt, gồm các API coverage và kiểm tra route PDF trả 404. Đã xác nhận bản Admin trên Vercel không gọi các API PDF.
- Đã áp dụng `V20261122_04` cho DB dùng chung sau khi triển khai và kiểm tra bản sao 819 dòng lúc chuyển đổi. PostgreSQL xác nhận đủ 5 bảng và 2 view PDF đã bị gỡ. Sau migration, health và API BCTC FPT trả HTTP 200. Hai API Local AI công khai hiện có vẫn trả HTTP 200. Luồng duyệt lệch nguồn và đăng nhập JWT đã có trên `main`; bản vá production chỉ mang thay đổi PDF.

# 22/11/2026 — Đơn giản hóa cấu hình đăng nhập

- Spring Security dùng `AccountPasswordEncoder` để kiểm tra mật khẩu trong `accounts`. Khi có chuỗi cấu hình, backend dẫn xuất khóa băm riêng và dùng HMAC-SHA256 trước BCrypt. Tài khoản cũ chỉ cập nhật hash sau khi kiểm tra đúng mật khẩu. Hàm ghi kiểm tra hash cũ và trạng thái tài khoản để tránh ghi đè một lần đổi mật khẩu đồng thời.
- Giữ `FINANCIAL_JWT_SECRET` là chuỗi text duy nhất ở production. Khi để trống trong môi trường local, backend dùng BCrypt thường và tự tạo khóa JWT theo tiến trình. Tài khoản đã nâng cấp hash cần cùng chuỗi cấu hình để đăng nhập.
- Deploy kiểm tra health, một request login thiếu thông tin trả 400 và API Admin thiếu JWT trả 401. CI giữ bài đăng nhập và cấp token thành công bằng tài khoản mẫu. Workflow deploy đã bỏ các biến username và password kiểm tra riêng.

- Java đóng gói thành công với 269 bài đạt. Kiểm thử JAR qua HTTP với PostgreSQL loopback xác nhận đăng nhập sai giữ hash cũ, đăng nhập đúng nâng cấp hash đúng một lần và JWT mở được API Admin. Workflow được kiểm tra cú pháp và chạy với Docker/HTTP giả lập. DB dùng chung giữ nguyên.

# 22/11/2026 — Dọn bảng và duyệt lệch nguồn

- DB dùng chung đã áp dụng `V20261122_01`. `roles` chỉ còn `ADMIN` và `USER`, tài khoản Admin hiện có vẫn đăng nhập bằng JWT. Đã bỏ `audit_logs` (0), `system_settings` (4), `data_lineage_events` (0), `news_crawl_controls` (1) và `data_correction_audit` (6.920). Hai trigger ghi bảng correction được gỡ trước khi bỏ bảng. Cấu hình mặc định đã nằm trong Java và cấu hình job. Bản sao cục bộ được kiểm tra danh mục trước khi xóa, ở `.local-handover/schema-clean-legacy-20261122.dump` và bị Git bỏ qua.
- DB dùng chung đã áp dụng migration mở rộng `V20261122_03`. Mã mới đưa version vào `PENDING_REVIEW` trước khi thay dữ liệu canonical nếu khác giá đóng cửa ngày trên cùng cơ sở giá hoặc lệch quá 0,1% doanh thu/lợi nhuận sau thuế khi cùng loại báo cáo, kỳ, phạm vi và tiền tệ. Giá đóng cửa trùng từ nguồn ưu tiên thấp hơn được bỏ qua. Giữ quy tắc nguồn chính thức rồi priority để chọn canonical mặc định. Một version duyệt chấp nhận cho phép builder dùng nguồn được duyệt, còn từ chối giữ dữ liệu hiện tại.
- Kết quả lệch nằm trong `validation_results`. Mở **Tác vụ & lịch sử → Validation & version → Phiên bản dữ liệu** và chọn **Duyệt lệch nguồn**. Chấp nhận mở thao tác build version đã chọn. Phân hệ giá so sánh ngày khi xác định được giá đóng cửa chưa điều chỉnh. Báo cáo thiếu thông tin để xác định cùng cơ sở so sánh vẫn theo luồng validation hiện tại.
- Java và FE đã bỏ worker lịch Admin riêng. Sử dụng cron/trạng thái bật trong `ingestion_jobs`, lịch sử `ingestion_runs` và cấu hình bật scheduler của Java. Ghi chú mới nhất lưu trên kết quả `validation_results`. Lịch sử lệnh vẫn nằm trong `admin_commands`. Sau khi phát hành Java và FE đồng bộ, áp dụng `V20261122_02` để chép ghi chú cũ mới nhất rồi xóa `admin_operation_events` và `admin_schedule_policy`. Migration có guard để dừng nếu phát hiện lịch riêng đang bật hoặc còn phạm vi job đã đặt.
- Giữ 5 bảng chứng cứ PDF trong đợt này. API coverage/disclosures/bindings/reconciliation và các truy vấn Local AI vẫn dùng chúng. Số dòng khi kiểm tra lần lượt là documents 702, facts 37, bindings 37, reconciliation 6, review 37. Quy tắc mới làm việc trên dữ liệu canonical và raw/version thông thường, không dùng danh sách 6 mã của luồng PDF.
- Đóng gói Java với 266 bài đạt và 121 bài theo điều kiện bị bỏ qua. Chạy thêm 16 bài Admin trên PostgreSQL loopback, ba bộ browser FE dùng fixture và thử cả ba migration trên PostgreSQL tạm. Bản Java đóng gói xác nhận schema và gọi thành công login, summary, data versions và trạng thái tài chính FPT bằng kết nối chỉ đọc tới DB dùng chung. Ca lệch nguồn và quyết định duyệt dùng fixture, không gọi nhà cung cấp bên ngoài.

# 21/11/2026 — Đăng nhập bằng tài khoản và JWT

- `POST /api/auth/login` nhận `username` và `password`. `AccountSecurityService` đọc `accounts` và `roles` qua JPA, xác thực hash BCrypt bằng Spring Security. Chỉ tài khoản `ACTIVE` có username duy nhất được đăng nhập. `ADMIN` hoặc `ROLE_ADMIN` trong DB cho quyền Admin.
- `JwtService` phát JWT 15 phút. `security/SecurityConfiguration` xác minh chữ ký, issuer, audience và hạn dùng ở API bảo vệ. Token tĩnh cũ bị từ chối. API dữ liệu công khai dưới `/api/v1/**` vẫn dùng được như trước. Audit Admin ghi username, worker nền ghi `SYSTEM_WORKER`.
- FE Admin và Swagger đều đăng nhập bằng tài khoản. JWT của FE giữ trong bộ nhớ. Hết phiên thì đăng nhập lại. Thay đổi vai trò hoặc trạng thái tài khoản áp dụng cho lần đăng nhập tiếp theo. JWT đã cấp có hiệu lực tối đa đến thời điểm hết hạn.
- Production cấu hình một chuỗi bí mật `FINANCIAL_JWT_SECRET` dạng text. Spring Security dùng tài khoản và vai trò hiện có. GitHub Actions kiểm tra health và phản hồi từ chối trên API bảo vệ. Bài đăng nhập thành công dùng tài khoản fixture trong CI.
- Java đóng gói thành công, 260 test đạt trong lần chạy chung. Có 122 test theo điều kiện bị bỏ qua ở lần này và hai suite dùng DB chung được loại khỏi lệnh chạy. Chạy riêng 17 test trên PostgreSQL 17.12 tạm. Java đóng gói gọi HTTP thành công qua login, session và OpenAPI bằng bản ghi tài khoản trong PostgreSQL loopback. Mật khẩu sai và token tĩnh bị từ chối, tài khoản USER nhận 403 tại API Admin. FE build thành công, 34 test đơn vị và ba bộ trình duyệt Admin đạt với fixture.

# 21/11/2026 — Admin dùng JPA và DTO

- Ba bảng `admin_commands`, `admin_schedule_policy` và `admin_operation_events` có entity và Spring Data JPA repository. Các truy vấn tổng hợp, metadata và duyệt bảng Admin dùng JPA EntityManager. Các API commands, summary và schedule có DTO trong `AdminConsoleDtos`; tên trường JSON phía FE giữ nguyên. Dữ liệu xem theo cột động vẫn theo danh sách bảng và bộ lọc cho phép.
- Worker khóa hàng chờ bằng PostgreSQL `FOR UPDATE SKIP LOCKED` rồi chuyển sang RUNNING trong cùng transaction. Lệnh trùng dựa vào các ràng buộc unique hiện có. Lease và kết quả vẫn kiểm tra chủ sở hữu. Lịch vẫn cập nhật theo version. Khóa advisory theo phiên kết nối của job được giữ ở lớp dùng chung.
- Java đóng gói thành công; 259 test đạt và 121 test theo điều kiện được bỏ qua trong lần chạy chung, ngoài hai suite mặc định trỏ DB dùng chung đã loại riêng. Chạy thêm 16 test Admin trên PostgreSQL 17.12 tạm qua loopback, tất cả đạt. Các bài kiểm tra xác nhận hai transaction lấy hai lệnh khác nhau, gửi cùng idempotency key chỉ ghi một lệnh và một audit, retry kế thừa run, replay giữ nguồn, kiểm tra version lịch và số liệu tổng hợp. Các service gọi provider dùng mock, DB và transaction dùng PostgreSQL thật.
- Chạy lại suite Admin bằng `DATA_ENRICHMENT_TEST_DB=1` và `mvn -Dtest=AdminCommandIsolatedIntegrationTests -Dfinancial.test.config=<file-test-properties> test`. Dùng cấu hình PostgreSQL dành riêng cho kiểm thử; suite tạo và dọn schema riêng. Bản thay đổi dùng các bảng và migration hiện có.

# 21/11/2026 — Bảo mật và tổ chức lại luồng Admin

- Request Admin đi qua `SecurityConfiguration` → controller → service nghiệp vụ → repository. API health và API User dưới `/api/v1/**` vẫn công khai. CORS được xử lý trong Spring Security. Các route Admin cũ, kể cả route ngoài `/api/admin`, vẫn yêu cầu quyền `ROLE_ADMIN`.
- Giữ cấu hình `FINANCIAL_ADMIN_API_TOKEN` với tên audit `DEDICATED_ADMIN_TOKEN`. Có thể cấp token theo định danh `financial.admin.credentials.<tên>` với `token`, `roles=ADMIN` và `email` tùy chọn. Xem file cấu hình mẫu. Quyền `AUDITOR` chưa được cấp route. Session và audit dùng danh tính của thông tin xác thực. Worker nền dùng `SYSTEM_WORKER`.
- `AdminConsoleController` trả DTO cho `/session` và `/runtime`. `AdminRuntimeService` đọc trạng thái DB, cấu hình lịch và worker. Cờ bật cho biết cấu hình được bật. Nhịp chạy và lịch sử thực tế vẫn xem ở luồng lịch và log.
- Mở `/admin-api-docs/index.html` trên origin Java để dùng Swagger. Đặc tả `/v3/api-docs/admin` cần token Admin. Swagger trên trình duyệt cho thử GET. Các thao tác ghi thường dùng có màn hình riêng trong FE. Catalog reflection `/api/admin/console/catalog` đã được gỡ.
- Nạp danh mục từ **Hệ thống → Danh mục & tài liệu API** hoặc POST API tương ứng khi cần. Đã bỏ năm tác vụ seed lúc khởi động. Bộ SQL hiện có dưới `db/manual/` vẫn dùng theo quy trình hiện tại. Còn thiếu một baseline tái dựng schema hoàn chỉnh và đã kiểm thử trước khi đưa SQL nền sang Flyway hoặc Liquibase.
- Java đã đóng gói thành công. Bản chạy cuối có 258 test đạt và 117 test cần điều kiện riêng bị bỏ qua. Hai suite trỏ DB dùng chung được loại khỏi lần chạy cuối. Kiểm thử Spring MVC đã xác nhận token theo định danh, từ chối auditor, Swagger, endpoint nạp và tham số audit với service/repository giả lập. Chưa nghiệm thu các thao tác ghi mới trên PostgreSQL riêng.
- FE Admin và User build thành công. Có 19 test đơn vị và ba bộ browser Admin đạt với fixture. Nhánh cả hai repo là `clean-admin-architecture`. Khi phát hành, cần đồng bộ thay đổi FE Admin với backend mới. Không có thay đổi Python, dự án huấn luyện Local AI hay dữ liệu production trong bản này.

# Ranh giới backend

Local AI chạy ở dự án huấn luyện riêng. Backend Java giữ API tài chính, vận hành và LLM news/forecast. Gỡ script huấn luyện, mô hình Suite, API Admin/User, cấu hình và migration riêng của Local AI khỏi source. Việc gỡ file trong Git không chạy SQL xóa bảng. Các mục lịch sử bên dưới mô tả phiên bản trước thay đổi này.

Kiểm thử mặc định sau khi gỡ: 272 bài đạt, 117 bài cần cấu hình riêng bị bỏ qua. Client API: 4 bài đạt. PostgreSQL cô lập: 26 bài Admin/User/market đạt. Sau sửa ánh xạ lỗi thiếu route, 6 bài MVC/kiến trúc đạt và các route Local AI cũ trả 404. Giữ migration chất lượng thị trường đang tạo cột giá, bảng khối ngoại/bản ghi tham chiếu và audit phục vụ backend.

# Cập nhật 19/11/2026 — tinh gọn lớp backend (nhánh `refactor/backend-consolidation`, chưa push)

- `src/main/java` 234 → 177 file: gộp seeder/config/scheduler, controller ingestion/master/prompt, DTO master/source thành record,
  API user 7 → 5 controller và 14 → 6 service, read service market, wrapper repository thừa, helper financial/forecast/LLM/news.
  Không đổi URL, JSON, schema, SQL, cờ cấu hình hay thuộc tính transaction. Bảng tên cũ → mới, các cặp cố ý giữ (ranh giới
  transaction) và phát hiện cần quyết: [BACKEND_CONSOLIDATION_20261119](BACKEND_CONSOLIDATION_20261119.md).
- Sửa thêm: catalog `/api/admin/console/catalog` trả đúng tên tham số path/query (trước là `"body"`, làm hỏng 47/90 form API
  nâng cao của FE Admin); route không tồn tại trả 404 `NOT_FOUND` thay vì 500.
- Kiểm thử: `mvn -o test` + `DATA_ENRICHMENT_TEST_DB=1 LLM_TEST_DB=1` (schema cô lập): 401 test, chỉ còn 2 lỗi cũ
  `NewsPipelineIntegrationFlowTests` và 6 lỗi cũ `ForecastPipelineIntegrationTests` (chạy trên commit gốc 6147774 cũng hỏng
  đúng 6 test này; cần `LLM_TEST_CONFIG=application-local.properties`). Jar mới trên localhost 8080 + DB thật:
  `scripts/user_api_smoke.py` PASS 38 route/60 request; admin GET 200, thiếu token 403. Chưa deploy.

# Cập nhật 12/11/2026 — dọn lớp admin (nhánh `refactor/admin-cleanup`)

- Xóa 20 entity + 20 JPA repository không dùng (account/user/watchlist/prediction/dataset…),
  `FinancialMetricBuildService` (wrapper rỗng), `JsonDatabaseSupport`, `LegacyQuoteIntervalRepairRunner` (sửa dữ liệu một lần, đã xong).
- Truy cập: `AdminAccessConfiguration` (đổi tên từ ForecastAdminAccessConfiguration) bảo vệ toàn bộ `/api/**`
  trừ `/api/health*` và `/api/v1/**` ở mọi profile; bỏ cờ `protect-all-api`. Trước đó profile mặc định để hở
  `POST /api/security-job-reconciliation/run` và `/api/external-financial-data/**` (gồm `/fetch`).
- Service không còn gọi ngược controller: `AdminAiActionService` gọi thẳng service domain; logic
  analyze recovery chuyển vào `NewsRecoveryService.analyzeApproved`. SQL trong `AdminConsoleController`
  chuyển vào `AdminConsoleReadService`/`AdminCommandService`; bỏ field injection.
- Gộp controller: `FinancialDataQualityAdminController` → `FinancialDataAdminController` (bỏ kiểm token trùng),
  `GeminiAdminController` + `NewsLlmAdminController` → `LlmAdminController`. URL giữ nguyên.
- Kiểm thử: 395 test, 2 lỗi có sẵn từ trước ở `NewsPipelineIntegrationFlowTests` (fixture HTTP 403 nay được phân loại
  URL_ONLY → SKIP theo P08; test chưa cập nhật, không đổi logic). Localhost 8094 + DB thật: 28 GET admin 200,
  route bảo vệ trả 403 khi thiếu token; lệnh `INGEST_VALIDATE_BUILD` FPT OHLCV 02–12/11 → ACTIVATED;
  `FORECAST_PREVIEW` SUCCEEDED (không gọi model). Chưa deploy.
- Hiệu năng: `GET /api/ingestions` (lượt chạy gần nhất) tải cả response_snapshot/response_text — 20 run ≈ 27 MB nén,
  mất 26–61 s nên FE timeout 8 s. Nay select đúng cột DTO: 0,09–0,5 s, nội dung khớp từng trường với bản dựng từ entity.
  Walk Chrome thật 9 mục/18 màn hình FE qua DB thật: 0 lỗi, 0 request ghi.

# Cập nhật 28/10/2026 — hợp nhất toàn bộ nhánh backend vào main

Đã merge API user và các nhánh còn lại theo yêu cầu mới. Mọi ref nhánh local/origin
đã nằm trong lịch sử main; các cảnh báo “chưa merge” bên dưới là snapshot cũ.
259 unit/contract + 4 client tests đạt, package thành công. Kiểm thử DB/HTTP thật
chưa nghiệm thu vì database cấu hình local timeout. Không deploy, không migration
public, không lấy file Local AI chưa commit. Xem [chi tiết merge và giới hạn](MAIN_MERGE_20261028.md).

## Cập nhật 26/10/2026 — tinh gọn user sau main

Main `046fdaf` đã push trước. Nhánh user nhận main một chiều (`17c12d4`), gom
12 controller user thành 6, giữ nguyên toàn bộ hợp đồng 37 API và service nghiệp vụ.
213 unit/contract tests, clean package, 59 HTTP requests DB thật chỉ đọc và 16
requests Chrome đều đạt. Không train/model call, ghi DB hoặc deploy; không merge
user về main. Xem [bản đồ lớp và giới hạn nghiệm thu](CONTROLLER_CLEANUP_20261026.md).

# Cập nhật 26/10/2026 — tinh gọn main trước

Gom 5 controller nhỏ thành MarketDataAdminController và FinancialDataAdminController;
admin 12 → 9 class, giữ 10 URL và hành vi cũ. [Chi tiết](CONTROLLER_CLEANUP_20261026.md).
203 unit/contract + clean build/package pass; 12 HTTP localhost thật, DB read-only,
không gọi mutation/provider. Không đổi service transaction/worker hoặc folder train.
Commit/push main trước khi chỉnh nhánh user; không deploy.

# Cập nhật 25/10/2026 — tra cứu Local AI và worker admin

Sửa trực tiếp main; [bàn giao và nghiệm thu](ADMIN_RESEARCH_BROWSER_20261025.md).
Thêm 5 dataset audit/tài liệu, exact filter, paging composite, search bỏ payload ẩn;
cấu hình tắt riêng command/schedule worker trên instance. FE main nối catalog/filter.
202 unit/contract + 13 PostgreSQL cô lập pass; FE build/11 unit/3 suite fixture và
Chrome thật 17 request qua DB read-only pass. Không sửa train, không deploy.
User API vẫn riêng feature/user-api, không merge vào main.

# Cập nhật 25/10/2026 — nguồn chi tiết cho user

`feature/user-api` tiếp tục riêng, không merge/deploy. [Bàn giao 37 GET](USER_PROVENANCE_20261025.md)
bổ sung lineage đúng ID giá và metric, client và OpenAPI giữ bigint string.
209 unit/contract + 16 PostgreSQL schema tạm + 4 client pass; 59 HTTP và Chrome
16 request trên DB thật read-only pass. Không sửa train Local AI. Admin được sửa
riêng trên main/FE main; không đưa API user lên main.

# Cập nhật 23/10/2026 — reader gói Local AI mới và client FE

Tiếp tục `feature/user-api`, chỉ push, **chưa PR/merge/deploy**.
Đọc 35 GET, registry Local AI thật và luồng browser (tài liệu cũ).
Thêm model catalog/per-security progress từ suite registry, nối availability/overview;
không xuất prediction nghiên cứu hoặc sửa thư mục train/checkout gốc.
Client FE có UUID/envelope/decimal string, chỉ GET không credential, TypeScript và
browser harness. 209 Java unit + 15 PostgreSQL cô lập + 4 client test pass;
54 HTTP bao phủ 35 GET và Chrome thật 12 request qua DB read-only pass.
Đối chiếu 11 model/218 input/218 result lưu trong DB; chưa gọi lại PKL hoặc nghiệm thu
UI user hoàn chỉnh. FE demo vẫn cần chuyển ID số/POST cũ sang hợp đồng mới.

# Cập nhật 23/10/2026 — ghép API user từ các dự án workspace

Tiếp tục `feature/user-api`, chỉ push, **chưa PR/merge/deploy**.
Đọc [33 API user, đối chiếu các dự án và giới hạn tích hợp](USER_API_INTEGRATION_20261023.md).
Thêm coverage/lineage/periods, financial matrix, screener/compare, company directory,
foreign/reference observations, security overview, AI availability và OpenAPI public.
209 unit/contract + 12 PostgreSQL schema tạm pass; 48 HTTP trên DB read-only pass,
bao phủ 33 GET và CORS. Chưa nghiệm thu UI user hoàn chỉnh hoặc production.
Local AI đang do chat khác sửa: chỉ đọc registry, chưa có reader công bố dự đoán
trong build này; không đưa output nghiên cứu/NPAT RESEARCH_ONLY ra user.
Không sửa checkout gốc, FE hoặc Python; không gọi job/model và không sửa DB public.

# Cập nhật 20/10/2026 — API đọc cho user, chỉ trên nhánh

Nhánh `feature/user-api` từ main 8a65bc5; chỉ push, **chưa PR/merge/deploy**.
Đọc [hợp đồng 19 API user và nghiệm thu](USER_API_20261020.md).
Gồm danh mục/hồ sơ mã, tổng quan, quote/chart, chỉ số/rổ, macro, báo cáo, metrics,
tin và kết quả phân tích đã được reader gốc chấp nhận. Không đưa code Local AI
checkout gốc vào nhánh. 206 unit/contract + 8 PostgreSQL schema tạm pass;
29 HTTP localhost dùng DB read-only pass, không token admin, không gọi model/job.
Snapshot và giới hạn dữ liệu được ghi trong báo cáo; không coi là chứng nhận đủ data.

# Cập nhật 20/10/2026 — luồng thao tác admin

Java #12 và FE #2 đã merge, runtime 874bb24 đã deploy và nghiệm thu nguồn thật,
API + Chrome desktop/mobile pass. [Bằng chứng và sửa tiến trình cuối](ADMIN_ACCEPTANCE_20261020.md)
ghi rõ run/version, 24 version chờ giữ nguyên, lỗi mixed-worker đã giữ audit và
sửa stage kết thúc. Bộ unit cuối 200 pass + 12 PostgreSQL cô lập đã pass.

Đọc [luồng admin, migration và bằng chứng](ADMIN_FLOWS_20261020.md).
Thêm pipeline nguồn → validation → build đúng version, tiếp tục nguồn đã lưu,
hủy lệnh chờ/retry có audit, lịch cron theo phạm vi mặc định tắt, ghi chú lỗi,
prompt version bất biến và màn hình forecast/news/recovery riêng. Java 210 test
pass (12 PostgreSQL schema cô lập), FE 11 unit + 3 suite Chrome mô phỏng pass.
Luồng nguồn FPT thật localhost đã ACTIVATED, resume không fetch lại, giữ nguyên
24 version chờ khác. Không chạy model, không đụng code Local AI checkout gốc.
Migration bổ sung đã áp dụng sau backup sổ lệnh. Khi nâng cấp phải tránh worker
hai phiên bản cùng nhận lệnh mới từ DB chung; xem sự cố nghiệm thu trong báo cáo.
FE chỉ merge, chưa tạo hosting. Bằng chứng server sau deploy được bổ sung riêng.

# Cập nhật 19/10/2026 — điều hành admin

Đọc [API, kiểm thử và giới hạn admin](ADMIN_CONTROL_20261019.md).
Đã bổ sung job đã tắt/chỉnh sửa job, lệnh nền có lịch sử/chống trùng,
tra cứu DB phân trang, catalog API theo bản đang chạy và build đúng một
market-price version. Toàn bộ đường quản trị dùng token riêng.
FE độc lập có màn hình vận hành/LLM/forecast/recovery theo hợp đồng API.
Không đưa code Local AI đang sửa ở checkout gốc vào release này.
Người dùng chọn chỉ merge FE, chưa tạo hosting mới.
Đã merge Python #7, Java #10, FE #1. Java runtime faa187b đã deploy thành công
qua workflow 39272419130 ngày 19/10, 14:50 UTC. Kiểm tra trình duyệt thật
và source → validation → targeted build trên server pass; version dbf17bf6
đã ACTIVATED, 6 luật PASS, giữ nguyên version chờ khác. Không chạy LLM.
Commit bàn giao sau đó chỉ cập nhật tài liệu; không thay code runtime này.

# Cập nhật 17/10/2026 — nghiệm thu dữ liệu nguồn cho Local AI

Đọc [báo cáo nghiệm thu](TRAINING_DATA_ACCEPTANCE_20261017.md) và
[hợp đồng/giới hạn dữ liệu](TRAINING_DATA_QUALITY_20261017.md) trước khi train.
Java/Python đã deploy và chạy source → validation → bảng cuối trên localhost/server.
Không chạy NEWS/LLM. Chưa đủ bằng chứng công bố lịch sử để chứng nhận point-in-time;
không thay ngày công bố bằng cuối kỳ + 90 ngày. Người dùng đã duyệt cấu hình secret
cho API quality; bản `4c978b1` đã deploy thành công. Nghiệm thu ngày 17/10 lúc
06:56 UTC: token hợp lệ trả 200, thiếu/sai token trả 403; NEWS/LLM và dữ liệu giữ nguyên.

# Cập nhật 13/10/2026 — fix phân loại chất lượng forecast trên main

FINANCIAL_SCENARIOS không còn gán cố định quality_status=WARNING. Kết quả
VALID khi các luật đều PASS; WARNING khi chỉ luật severity WARNING FAIL;
ERROR/CRITICAL FAIL chặn publish. Giữ 7 luật bắt buộc có severity chặn lỗi;
hỗ trợ luật bổ sung, gồm FORECAST_DATA_LIMITATIONS chọn limitationPrefixes
từ catalog DB. Không tự seed cảnh báo hoặc đổi catalog public.

Writer INSERT và revalidation UPDATE lấy nhãn từ evaluation; reader/cache
kiểm tra đủ audit của đúng vòng thay vì count(PASS)=7. Thiếu/FAIL audit chặn lỗi
không đọc/cache như hợp lệ. Fingerprint engine v2 ngăn dùng cache policy cũ;
nhãn WARNING lịch sử cần revalidate qua API sau deploy, không sửa bằng SQL hàng
loạt. VALID xác nhận response đạt luật, không xác nhận accuracy/backtest.

235 tests pass (172 unit/contract, 38 forecast PostgreSQL integration, 20 NEWS
LLM và 5 recovery integration), 0 failures/errors/skipped; verify/package pass.
Provider mock, schema DB cô lập; không gọi Gemini thật, sửa DB public hoặc deploy
server. Fix riêng từ main 8babf09, không đưa P02/L05/P06/P08/L03 chưa merge vào
main. Chi tiết: [FORECAST_VALIDATION_QUALITY_20261013.md](FORECAST_VALIDATION_QUALITY_20261013.md).
# Cập nhật 12/10/2026 — P06, P08 và L03

Java tiếp tục nhánh `feature/forecast-periods-and-health`; Python main đã push
`b33dff1` và Vercel production READY đúng commit. P06 thêm contract metadata
tài chính có evidence ở Python và provenance/period_basis ở Java; không đoán
ngày công bố hoặc đơn vị khi nguồn không cung cấp. P08 tách validation URL_ONLY,
lưu link khi fetch lỗi, cho phép nâng cấp nội dung cùng bài. L03 thêm coverage
macro thiếu/cũ theo series trong input/hash, forecast prompt version 6.
Không triển khai L01/L02/L04/L06; giữ P03 và chưa thêm khóa P05.

Migration P06 áp public 00:13:01 giờ VN: 3.929 báo cáo, 281.097 items và 50 luật
validation cũ giữ nguyên; thêm cột/constraints/luật mới, có backup private và
đối chiếu idempotency. 250 test Java khác nhau đã pass qua regression và chạy
bổ sung recovery, Python 16 pass. Adapter Java gọi Python Vercel thật và đi qua
raw validation/build trong schema cô lập; NEWS failure/success và LLM dùng mock.
Chưa deploy Java server hoặc kích hoạt prompt v6 ở DB thật; seed prompt sau
deploy runtime mới. Không chứng nhận đầy đủ metadata lịch sử hay accuracy.
Chi tiết: [FINANCIAL_METADATA_NEWS_MACRO_20261012.md](FINANCIAL_METADATA_NEWS_MACRO_20261012.md).

# Cập nhật 11/10/2026 — health DB và kỳ dự báo

Nhánh mới `feature/forecast-periods-and-health` xuất phát từ main `8babf09`;
triển khai riêng P02/L05 theo yêu cầu. `/api/health` kiểm tra DB với deadline,
`/api/health/live` kiểm tra liveness. Dự báo có kỳ cố định và target scope; bản
mới đạt validation thay bản cùng kỳ/scope, giữ lịch sử và các quý khác. Request
ngày chốt cũ hơn không thay bản mới. Các cải tiến P05/P06/P08/L01/L02/L03 vẫn là
đề xuất, không tự triển khai. Giữ writer nguồn P03 và context L04 hiện tại.

Migration `V20261011_01__forecast_result_periods.sql` đã áp DB thật 23:23:58 giờ VN:
23 results/45 runs giữ nguyên, backfill 6 financial results, nội dung response và
audit không đổi; có backup private và đối chiếu idempotency. Trigger tương thích
INSERT từ runtime cũ. Runtime cũ vẫn có logic UPDATE theo as_of_date; chỉ runtime
mới bảo đảm đầy đủ việc giữ các kỳ độc lập khi cùng ngày chốt.

Kiểm thử 23:30: 176 unit/contract + 40 forecast PostgreSQL integration schema cô lập
pass, không failed/errors/skipped; provider mock. Không deploy server hoặc đổi
active prompt DB thật. Sau deploy nhánh mới mới seed forecast prompt v5 để dùng
explicit forecastPeriodEnd; request mặc định vẫn dự báo cuối quý tương lai theo
horizonQuarters. Chưa thêm scheduler theo quý hoặc kiểm chứng accuracy/backtest.
Chi tiết: [FORECAST_PERIODS_AND_HEALTH_20261011.md](FORECAST_PERIODS_AND_HEALTH_20261011.md).

# Bàn giao hiện hành — nhánh main, hợp nhất 10/10/2026

Nhánh mặc định GitHub là **main**. Bản source hợp nhất giữ MACRO, NEWS/LLM,
enrichment, metrics và STOCK_PRICE; xem [MAIN_CONSOLIDATION_20261010.md](MAIN_CONSOLIDATION_20261010.md)
để đọc PRs, xung đột đã xử lý, 244 kiểm thử pass và smoke localhost của bản tổng hợp.
Deploy là thao tác thủ công từ main; chưa deploy/áp migration server trong đợt này.
Các phần dưới giữ snapshot lịch sử theo ngày/nhánh, không ghi đè trạng thái hiện hành.

> Tích hợp metrics 10/10/2026: giữ một writer provider và một calculator actual có provenance; job legacy dùng chung HistoricalFinancialMetricService. Bản tổng hợp pass 172 unit/contract và 72 PostgreSQL integration schema cô lập (provider mock), 0 failed/errors/skipped; chưa deploy server.

> Tích hợp 10/10/2026: giữ pipeline MACRO từ master và luồng LLM. Bằng chứng macro: [MACRO_HANDOVER_20261009.md](MACRO_HANDOVER_20261009.md). Bản hợp nhất đang kiểm thử, chưa triển khai server.

# Bàn giao dự án và ngữ cảnh công việc đang tiếp tục

> **09/10/2026 — làm giàu dữ liệu nguồn, nhánh `fix/data-enrichment`:** DB thật đã
> tăng 10→25 mã, 66.006 nến ngày canonical; mỗi mã 42 quý × 3 báo cáo đến Q2/2026
> và 10 năm × 3 báo cáo năm 2016–2025. Có 6.660 chỉ số mới canonical/VALID,
> tính/ghi bằng Java qua API và pipeline Python thật; không chạy NEWS/LLM.
> Còn gap giá GAS/VND 2019, TCB bắt đầu IPO 2018 và Q3/2026 chưa có nguồn.
> Sửa item_code dài, daily backfill và nối FINANCIAL_METRIC_BUILD/API tỷ lệ lịch sử.
> 153 unit/contract + 5 PostgreSQL schema cô lập pass (integration dùng provider mock,
> backfill live dùng provider thật). Chưa merge/deploy; không coi các lỗi LLM hoặc
> metadata/replay cũ đã được xử lý. Chi tiết/nghiệm thu: [DATA_ENRICHMENT_20261009](DATA_ENRICHMENT_20261009.md).

> Kiểm nghiệm localhost mở rộng 10/10/2026: 32 integration schema cô lập (Gemini
> mock) + 146 regression pass, 4 skipped. API thêm validationRoundId; nghiệm thu
> đúng 7 luật ở vòng hiện hành khi audit có nhiều round. FPT thật đã lưu revalidate
> SUCCESS, 8 concurrent cache requests đều CACHED, không thêm provider attempt.
> Kiểm horizons 1–8, cutoff, stale/provenance, response lỗi và claim đồng thời đạt.
> Chỉ chạy localhost theo yêu cầu, chưa đo accuracy/backtest. Xem
> [biên bản kiểm nghiệm mở rộng](FORECAST_LOCALHOST_VERIFICATION_20261010.md).

> Bổ sung 10/10/2026 trên `feature/stock-price-scenarios` (checkout riêng): thêm
> STOCK_PRICE vào forecast, sửa horizon thành cuối quý tương lai thứ n, chứng minh
> đơn vị/giá nền từ raw, thêm SMA20/SMA60/return20 và schema v2/prompt version 4.
> Regression trước đó 146 pass; đợt sửa prompt đã chạy lại 18 integration schema
> cô lập pass (Gemini mock). Live sau cập nhật private config: Gemini HTTP 200,
> đủ 6 targets, 7 luật PASS, Java projections đúng và replay CACHED; không mock.
> Run `c1d02bfd-5caa-4268-b603-cd11a865bedf`, result WARNING/PARTIAL; 10 macro có
> trong input nhưng output không cite macro nên macro_used=false. Version 4 làm
> rõ cờ này sau một response v3 bị REJECTED; giữ nguyên validator và audit cũ. Xem
> [biên bản chạy và lý do WARNING](FORECAST_LIVE_CHECK_20261010.md).
> Không merge master hoặc restart NEWS; Java vẫn chỉ chạy localhost test. Xem [STOCK_PRICE_SCENARIOS](STOCK_PRICE_SCENARIOS.md)
> và [đề xuất dữ liệu nhà phân tích](ANALYST_DATA_REQUIREMENTS.md). Bằng chứng cũ dưới đây giữ lịch sử.

> Cập nhật 08/10/2026: lịch sử từng lần gọi model nằm trong mảng JSONB `llm_runs.attempts`, không còn bảng log attempts riêng. Xem [hướng dẫn chuyển đổi](LLM_ATTEMPTS_MERGE.md). Các kết quả kiểm thử cũ bên dưới là bằng chứng của thời điểm ghi báo cáo.

Đây là điểm đọc đầu tiên cho dev, BA hoặc AI tiếp quản. Snapshot nền ngày
**07/10/2026, giờ Việt Nam** chỉ đọc code/Git và tests, không truy vấn lại DB.
Đợt **08/10/2026** đã gộp log model vào `llm_runs.attempts` cho NEWS, forecast và
recovery, thực hiện migration DB thật: giữ nguyên 42 runs, 59 attempts, 22 results,
đối chiếu toàn bộ nội dung từng log trước khi bỏ bảng log cũ. Backup riêng tư ngoài Git.
185 tests pass (144 unit/contract, 41 integration PostgreSQL schema cô lập); provider
trong integration là mock, không gọi Gemini/Python thật hoặc triển khai server.
Code mới chỉ cập nhật `feature/llm-processing`; không đổi `master`.
Chi tiết migration, giới hạn nghiệm thu và cách deploy: [LLM_ATTEMPTS_MERGE.md](LLM_ATTEMPTS_MERGE.md).

## 1. Git và phạm vi công việc

- Repo Java: `https://github.com/Lamprro/HE_THONG_DATA_TAI_CHINH_BACKEND_TEST`.
- Nhánh chính GitHub là `master`; đã xác nhận không có `main` ngày 07/10/2026.
- Nhánh tiếp tục phát triển: `feature/llm-processing`, tạo từ `aaa7d8d` trên master.
- Commit code snapshot: `5343f81` — `feat(llm): gửi dữ liệu news và tài chính sang LLM để xử lý`.
  Gồm 131 file source, prompt/schema, migration thủ công, tests, scripts và tài liệu.
  Đã push; chưa merge. Các sửa còn tồn đọng được chủ động lưu ở nhánh để sửa tiếp.
- Những phần đã push lên master trước đó: chọn API source `eb3bd7c`, chuẩn hóa giá
  `7c8bec3`, ngày chỉ số `6b99e43`, đọc nhãn báo cáo `0300054`, release note `aaa7d8d`.
- Python upstream là repo riêng: `https://github.com/Lamprro/HE_THONG_DATA_TAI_CHINH_TEST`.
  Các thư mục checkout Python/FE có trong workspace không thuộc commit backend này.
- `docs/db-backups/`, `test.txt`, khóa và `application-local.properties` được giữ ngoài Git.
  Không có backup riêng tư trong clone mới; chuẩn bị backup môi trường đích trước migration.

Yêu cầu hiện tại là lưu đầy đủ code/tài liệu để tiếp tục sửa trên nhánh LLM.
Chưa có kết luận các phần còn dở đủ điều kiện merge hoặc bật scheduler trên server.

## 2. Mục tiêu và quy ước nghiệp vụ đã thống nhất

Phạm vi dữ liệu ban đầu gồm FPT, ACB, BID, HPG, VCB; mục tiêu backfill là năm năm
cho các dataset được cấu hình. Đây là yêu cầu về coverage, không phải khẳng định
mọi bảng đã đủ năm năm. NEWS không triển khai thêm job tin chung trong phạm vi này.

Nguồn dữ liệu đi qua API Python mà Java đang tích hợp. Không thay pipeline bằng
script/fetcher độc lập để tạo cảm giác đã test. Hợp đồng response thật quan trọng hơn
so sánh chuỗi version health với code local. Phải đọc HTTP trong envelope, dữ liệu,
mã chứng khoán, đơn vị và metadata nguồn, không lấy bản ghi đầu tiên thay toàn bộ batch.

Giữ URL hợp lệ khi không lấy được body để người dùng đọc link. Trùng URL/body không
tạo news_article thứ hai. Bài đã có có thể nhận thêm quan hệ company/security nguồn;
chỉ khi có đóng góp quan hệ mới thì ACTIVATED, trùng hoàn toàn thì REJECTED hoặc
không tạo data_version. Đây là tiêu chuẩn cần giữ và kiểm thử, không suy từ tên status.
SOURCE_JOB phải giữ kể cả body không nhắc mã nguồn; TEXT_MATCH lưu bằng chứng riêng.

Ngày đăng là `published_at` của từng bài; `crawled_at` là lúc tải. Ngày nghiệp vụ dùng
Việt Nam; lưu Instant UTC tương đương không phải sai múi giờ. QUOTE là snapshot,
OHLCV là nến ngày; không coi nhiều snapshot một ngày là bản ghi daily bị trùng.

## 3. Kiến trúc và các điểm vào code

Package gốc: `src/main/java/com/hethongdata/taichinh/`.

| Luồng | Điểm vào và lớp chính | Bảng/kết quả |
| --- | --- | --- |
| Thu thập API | controller ingestion → IngestionJobService/IngestionService → PythonExternalFinancialDataAdapter → IngestionCompletionService | ingestion_runs, raw_payloads |
| Kiểm định raw | ValidationJobService → ValidationRuleExecutionService → finalize run | validation_results; một data_version cho run đủ điều kiện |
| Giá cổ phiếu | MarketPriceWorkflowService → MarketPriceWorkflowPersistenceService → MarketPricePayloadParser | market_prices, canonical theo source và khóa nghiệp vụ |
| Chỉ số/rổ | MarketIndexWorkflowPersistenceService → MarketIndexPayloadParser | index_prices, security_index_memberships |
| Báo cáo tài chính | FinancialStatementBuildService → FinancialStatementBuildPersistenceService | financial_periods, financial_statements, financial_statement_items |
| NEWS nguồn | NewsWorkflowService → NewsWorkflowPersistenceService, NewsUrlNormalizer, NewsCompanyMatcher | news_articles, news_article_companies |
| NEWS LLM | NewsLlmAdminController → NewsLlmService → NewsLlmContext → LlmRunStore/GeminiLlmGateway → LlmValidationService | llm_runs/attempts, validation_results, llm_results |
| Financial LLM | FinancialForecastAdminController → FinancialForecastService → ForecastContextService/FinancialRatioCalculator → ForecastPromptService/ForecastRunStore → GeminiLlmGateway/ForecastValidationService | financial_metrics tính bằng Java; llm_results dạng kịch bản |
| Recovery NEWS | NewsRecoveryAdminController → NewsRecoveryService/Store/Catalog/Validation; SafeDocumentDownloader, NewsDocumentReader, CloudinaryDocumentStorage | proposal và manifest trong llm_runs; bài gốc chỉ đổi sau approve |

Validation raw chặn cả ingestion_run nếu có lỗi blocking; không tách run để lách lỗi.
Ingestion SUCCESS chỉ chứng minh đã lưu raw, không chứng minh builder/coverage hoàn tất.

## 4. Đầu vào/đầu ra LLM và cách lưu

Bổ sung 08/10/2026: [NEWS_LLM_JSON_FIELD_MAP](NEWS_LLM_JSON_FIELD_MAP.md) ghi rõ
tất cả trường input/output NEWS, nguồn DB, prompt/schema và mapping lưu trữ.
Các ví dụ cấu trúc là minh họa, không phải dữ liệu chạy thật; không đổi code/runtime.

Cập nhật tài liệu 08/10/2026: xem [sơ đồ code NEWS → LLM](NEWS_LLM_CODE_DIAGRAMS.md).
Sơ đồ phân biệt JSON bài báo với request Gemini đầy đủ, có prompt và schema output;
đồng thời nối API/scheduler → claim → call → audit → validate → publish. Chỉ sửa tài liệu,
không chạy lại DB/Gemini và không coi các lỗi tồn đọng dưới đây đã được xử lý.

NEWS thường đọc `news_articles` có body đủ điều kiện cùng title, ngày đăng, quan hệ,
provenance và hash nguồn. SUMMARY trả tổng quan/sections; DETAIL trả loại văn bản,
sự kiện và tác động công ty; FINANCIAL_FACTS trích số liệu thực tế/dự báo/kế hoạch
được bài nêu. Task FACTS cần DETAIL hiện hành chỉ ra có số liệu hoặc forecast.
URL-only trả SKIPPED ở luồng phân tích thường; không sinh phân tích từ body rỗng.

Financial context đọc báo cáo current/canonical theo cutoff, giá đóng cửa ngày gần nhất,
metrics đủ điều kiện và macro nếu có. Chưa đưa NEWS/index/memberships vào context forecast.
Năm target hiện có: NET_PROFIT, PRETAX_PROFIT, TOTAL_ASSETS, OWNERS_EQUITY, LIABILITIES.
Java tính tỷ lệ/công thức và projections; LLM tạo giả định growth và giải thích ba
kịch bản bear/base/bull. Đây chưa phải forecast được backtest hoặc xác suất thống kê.

| Thành phần | Trách nhiệm |
| --- | --- |
| llm_prompt_templates | task/version, prompt, request/response schema, checksum và enabled |
| llm_runs | input snapshot, nguồn, template, output, trạng thái và lỗi |
| llm_runs.attempts | từng lần gọi/fallback model, HTTP, latency, token, request/response audit |
| validation_rules | catalog cấu hình; executor Java thực hiện các loại luật hỗ trợ |
| validation_results | audit từng round; LLM_OUTPUT có llm_run_id/validation_round_id, tách RAW_PAYLOAD |
| llm_results | kết quả JSON đã validate, liên kết nguồn NEWS hoặc company/security; lịch sử và current |

Không dựng ingestion/raw/data_version lần nữa cho response LLM. Luật trong DB không
thay thế executor Java, JSON schema và kiểm tra nghiệp vụ trong code. Prompt/schema
thay đổi phải tăng version; không ghi đè âm thầm version đang dùng. Response được lưu
trước validation; pending/revalidate tái dùng output đã lưu thay vì gọi provider lại.
Không publish khi source/prompt/luật đã đổi hoặc có lỗi blocking. CACHED là tái sử dụng
kết quả phù hợp fingerprint, không phải một lần gọi Gemini mới.

Recovery URL-only đi qua Gemini URL Context, không gọi Python fetch lại. Tài liệu được
tải có giới hạn và lưu Cloudinary; PDF/Office/text được xử lý theo reader hiện có.
Code hiện có nhánh đọc PNG/JPEG trực tiếp; yêu cầu trước của người dùng là bỏ qua ảnh,
nên cần chốt/sửa lại phạm vi này trước nghiệm thu. Proposal luôn chờ admin, dù validation
pass; approve kiểm lại nguồn/hash/luật, cập nhật body và retire kết quả cũ. Sau approve,
analyze mới chạy các task NEWS bình thường. Không khẳng định một lần gọi AI xử lý hết.

## 5. Bằng chứng kiểm thử và giới hạn

Ngày 07/10/2026, đã xuất đúng index vào `target/release-llm-20261007/` rồi chạy
Maven trên bản source chuẩn bị commit: **144 tests, 0 failures, 0 errors, 0 skipped**
trong 22 test suites. Build source và test source thành công. Đây là kiểm thử unit/
regression, có mock; không phải live provider hoặc DB end-to-end.

Lệnh tái chạy nhóm này từ checkout có JDK 21/Maven:

```powershell
mvn '-Dtest=*,!FinancialDataApplicationTests,!NewsPipelineIntegrationFlowTests,!RealDatabaseNewsFlowVerificationTest,!NewsLlmIsolatedIntegrationTests,!ForecastPipelineIntegrationTests,!NewsRecoveryIsolatedIntegrationTests' test
```

Các lớp bị loại cần context/DB hoặc môi trường opt-in; không được ghi chúng là đã pass.
Test DB opt-in dùng `LLM_TEST_DB=1` hoặc `RECOVERY_TEST_DB=1`; phải đọc setup từng lớp
và chuẩn bị schema cô lập trước chạy. RealDatabaseNewsFlowVerificationTest hiện disabled
vì có nguy cơ ghi mock vào DB dùng chung. Không chạy toàn suite vào DB nghiệp vụ tùy tiện.

Bằng chứng live **lịch sử ngày 04/10/2026**, xem NEWS_RECOVERY_FLOW_AND_TESTS:
URL-only có response nhưng thiếu body/evidence/retrieval; bài khác Gemini 403 bị từ chối
quyền project; Cloudinary runtime chưa ready. Chưa xác nhận chuỗi upload PDF thật →
Gemini đọc → admin approve → phân tích thành công. Các số đếm DB ở báo cáo cũ đều là
snapshot lịch sử, cần query lại trước báo cáo tình trạng hiện tại.

## 6. Các việc còn dở và thứ tự tiếp tục

| Việc | Trạng thái/bước cần làm |
| --- | --- |
| Hợp đồng URL lỗi | Code articleDraft chỉ fallback FAILED; báo cáo thật từng có SKIPPED/404. Đồng bộ raw validation và builder để URL hợp lệ vẫn được giữ; test response thật từ Python. |
| Kỳ forecast | Đã sửa trên feature/stock-price-scenarios: quý tương lai thứ n; test biên quý/năm nhuận và API preview pass. Chưa merge sang các nhánh/runtime khác. |
| Financial metadata | Scope/unit/currency/riêng quý-lũy kế/publication cần xác minh nguồn; không lấy created_at thay ngày công bố để tuyên bố backtest point-in-time. |
| Stale replay financial | Persistence có nguy cơ raw cũ thay current mới; bổ sung kiểm tra thứ tự và test replay trong DB cô lập. |
| Kịch bản dự báo | Cần chốt sensitivity độc lập hay financial projection cân đối; kiểm tra assets = liabilities + equity và cách hiểu bear/bull theo ngành. |
| Admin toàn hệ thống | Code hiện bảo vệ forecasts/llm/news-recovery bằng token. Chưa có bằng chứng mọi ingestion/master/validation/admin khác có RBAC tập trung. |
| Provider/config | Xác nhận runtime nhận khóa và model thật hỗ trợ; không coi danh sách model mặc định là danh sách khả dụng. Lỗi quota/quyền phải có giới hạn retry. |
| Recovery ảnh/tài liệu | Đối chiếu yêu cầu bỏ qua ảnh với reader PNG/JPEG hiện có; nghiệm thu upload, tài liệu thật, admin review và validation. |
| Nhiều worker | Nghiệm thu claim/retry, run treo, unique/canonical, pending sweep và race bằng DB staging. |
| Coverage | Đo lại theo symbol/dataset/kỳ, nêu gap; macro/rổ/metrics và raw-only datasets không mặc nhiên đầy đủ. |
| Release | Migration có thứ tự trên schema staging, quyền/cấu hình, smoke thật từng dataset rồi mới đánh giá PR/merge và bật scheduler. |

Đợt tiếp theo nên bắt đầu bằng contract URL lỗi và kỳ forecast vì đã có phát hiện
cụ thể; sau đó metadata/replay và quyền admin. Đây là kế hoạch, **chưa được triển khai
bởi lần cập nhật tài liệu này**. Không tự đánh dấu lỗi đã sửa chỉ vì 144 tests hiện pass.

## 7. Cấu hình, migration và tài liệu đọc tiếp

Dùng `application-local.properties.example` làm mẫu, điền private local/env.
Các nhóm chính: DB/Redis, Python adapter, `financial.llm.*`, token admin riêng,
`financial.documents.cloudinary.*` và scheduler allowlist. Không dùng Gemini key làm
token admin. LLM, seeder và scheduler là opt-in; đọc cấu hình profile trước khởi động.
File `application-five-symbols.properties` là profile giới hạn, không bật theo suy đoán.

Migration nằm trong `src/main/resources/db/manual/`, tên ngày/version tăng dần từ
V20260919 đến V20261004_06. Đó là script **thủ công**, không bằng chứng mọi database
đã được migrate. Kiểm tra precondition/constraint, backup và schema thật; migration
bỏ bảng legacy yêu cầu bảng rỗng. Không chạy SQL cleanup tùy tiện trên môi trường chung.

| Tài liệu | Dùng để |
| --- | --- |
| [LLM_FLOW_DEV_BA](LLM_FLOW_DEV_BA.md) | chuỗi lớp/phương thức, request/response và xử lý trường hợp |
| [LLM_NEWS_PIPELINE](LLM_NEWS_PIPELINE.md), [LLM_SHARED_VALIDATION](LLM_SHARED_VALIDATION.md) | hợp đồng NEWS, prompt, publish/revalidate và audit |
| [FINANCIAL_FORECAST_ADMIN_API](FINANCIAL_FORECAST_ADMIN_API.md) | target, công thức và DTO/API forecast |
| [NEWS_RECOVERY_FLOW_AND_TESTS](NEWS_RECOVERY_FLOW_AND_TESTS.md) | proposal, approve/reject, tài liệu và giới hạn kiểm thử live |
| [PRODUCTION_DATA_FLOW_REVIEW](PRODUCTION_DATA_FLOW_REVIEW.md) | phát hiện theo bằng chứng ngày 04/10, cần đối chiếu với code mới |
| [RELEASE_NON_LLM_20261004](RELEASE_NON_LLM_20261004.md) | các commit đã có trên master và phạm vi kiểm chứng |
| [GEMINI_LOCAL_SETUP](GEMINI_LOCAL_SETUP.md) | cấu hình và vận hành local |

Các tài liệu chi tiết giữ lịch sử để truy vết. Khi mâu thuẫn, dùng code hiện hành
để xác định implementation và bằng chứng đúng môi trường/ngày để xác định đã chạy
thành công hay chưa; ghi lại chênh lệch thay vì chọn kết luận thuận lợi hơn.

### 24/10/2026 — sửa CafeF, VNStock và metadata FPT

Đọc [FINANCIAL_DATA_REPAIR_20261024.md](FINANCIAL_DATA_REPAIR_20261024.md) để nối FE.
Python main đã lên Vercel 0.7.1, build 25fdde9. Đã sửa parser CafeF, cài đúng
VNStock/vnai và khóa dependencies, bổ sung nguồn tài liệu công bố FPT.
Java giữ metadata có bằng chứng, bỏ qua dòng VNStock toàn ô trống, lưu PDF/SHA
và lỗi upstream, thêm ba API admin để xem chất lượng, danh sách và refresh tài liệu.

Migration đã qua kiểm tra schema riêng, rollback và bốn constraint âm rồi mới áp
DB thật. Đã thêm 88 tài liệu; refresh lặp không thêm bản ghi trùng. Chín request
Spring -> Vercel -> provider -> DB đều HTTP 200, ACCEPTED và parse thành công.
HTTP Java thật: thiếu quyền trả 403; đọc và refresh có quyền trả 200.
32 Java tests và 36 Python tests PASS; Python được kiểm trên 3.12 với lockfile và
3.13. Unit tests dùng fixture/mock; các lần nghiệm thu nguồn và DB là dữ liệu thật.

Đã tải lại tám PDF, SHA không đổi; tám giá trị VNDirect vẫn khác tài liệu của chính
kỳ đó. Đọc PDF xác nhận số vendor của 2022Q2, 2024Q2, 2024Q4 và 2025Q2 khớp cột so sánh
ở báo cáo năm sau. Chi tiết đối chiếu tiếp theo xem báo cáo ở trên. Không gán ngày
bản cũ cho giá trị cập nhật sau, không chạy build canonical hoặc train/promote model.
FPT còn 156 báo cáo canonical thiếu ngày/scope/revision được xác minh; 88 tài liệu
mới không tự chứng nhận phiên bản số liệu vendor. Bằng chứng nằm trong
`artifacts/financial-provider-repair-20261024`.

### 24/10/2026 — liên kết phiên bản và nghiệm thu production cục bộ

Đợt mới thay thế kết luận snapshot FPT ở mục trên. Đọc
[FINANCIAL_PRODUCTION_REVIEW_20261024.md](FINANCIAL_PRODUCTION_REVIEW_20261024.md)
để xem API, migration, cấu hình và giới hạn còn lại.

Đã mở registry chính thức FPT/HPG/VNM/ACB; DB có 392 tài liệu duy nhất
(121/173/78/20), 37 liên kết giá trị và sáu bằng chứng đối chiếu bổ sung.
FPT có 5/8 giải thích khớp số, ba trường hợp còn dư 11/1/1 đồng. Không sửa số vendor
hoặc backdate bản cập nhật. ACB 2020–2023 chưa lấy được ngày công bố xác minh;
21 mã khác chưa có adapter nguồn công bố chính thức. 3.900 canonical statements
vẫn thiếu ngày/scope gắn đúng giá trị; chưa chứng nhận dataset point-in-time.

Đã sửa thiếu kỳ khi lưu forecast, phân biệt kỳ và nhóm target, chặn bản as-of cũ
thay kết quả mới, sửa biên cuối quý. Profile production bảo vệ mọi API trừ health,
kiểm token/CORS/schema; đồng bộ mapping CHAR theo DB. Thêm CI và Docker non-root.

Bằng chứng mới: 45 Python tests; 221 Java tests đạt gồm 44 tích hợp schema cô lập
(LLM mock). 18 request CafeF/VNStock/VNDirect cho ba mã đều ACCEPTED và parse được.
Production profile cục bộ validate schema đạt, HTTP 403/200 đúng quyền, bốn nguồn
Spring -> Vercel -> DB thành công. HPG trang 1–24 và VNM 2020–2026 đã gọi;
bốn request ACB lịch sử bị chặn, không ghi thành metadata đủ chuẩn. Migration
02/03/04 và import evidence đã rehearsal riêng trước khi áp DB thật.

Python main/Vercel 0.7.2 a5bb3c4. Java commit 0013434/d47606b/9be189a trên
fix/financial-metadata-flow, PR #14 vào feature/llm-processing. Chưa merge master,
chưa deploy Java production, chưa bật shared token Vercel, chưa test Docker/load/
backup restore, chưa có auth người dùng cho FE. Các phần local AI/KBS/FE dở ở
checkout gốc không được gom vào release này. Không train/promote model trong đợt này.

### 24/10/2026 lúc 12 giờ 30 — EIB HSG và kiểm tra nội dung nguồn

Đọc bản cập nhật FINANCIAL_PRODUCTION_REVIEW_20261024.md. Python main/Vercel
0.7.4, SHA 8259a5d. Java vẫn ở fix/financial-metadata-flow, PR #14 vào
feature/llm-processing. Các commit b1c9bd4, d472ead và e9fe76c bổ sung nguồn
EIB/HSG, kiểm tra CafeF/niên độ và sửa lưu PDF lớn. Chưa merge master.

DB hiện có 613 tài liệu duy nhất: FPT121, HPG173, VNM78, ACB20, EIB111, HSG110.
HSG đã gọi trang 1–20; các trang sau chưa nghiệm thu. HSG dùng niên độ tháng10–9;
không tự dịch chuyển quý vendor khi chưa biết cách đánh số của nguồn. EIB dùng
published_start; ngày đăng lại trên các trang lưu trữ cũ không chứng nhận vintage
gốc. Còn19/25 mã chưa có adapter công bố. Canonical vẫn3900 báo cáo thiếu metadata
đúng phiên bản; không promote canonical hoặc train model trong đợt này.

Phát hiện CafeF EIB/ACB trả số ngân hàng dưới tên chỉ tiêu doanh nghiệp thường.
Kết luận18 request trước đạt cấu trúc không đồng nghĩa đúng ngữ nghĩa. Python chặn
mẫu sai; Spring kiểm công thức trên raw cũ trước build, có replay dữ liệu thật.
Lượt mới18 request:13 parse ngay,4 bị chặn đúng,1 lỗi HSG tạm thời đã gọi lại đạt.
VNStock HSG ban đầu502 nhưng lần gọi lại qua pipeline thật thành công.

PDF EIB thiếu intermediate TLS, đã bổ sung CA công khai được kiểm chain; không
tắt verify. Tệp15.427.322 byte vượt giới hạn chuỗi JSON mặc định sau base64;
đã tách mapper tài liệu nội bộ và cấu hình Hibernate đọc35MiB, PDF vẫn giới hạn25MiB.
Spring -> Vercel -> nguồn -> DB -> đọc lại đạt với PDF EIB và HSG, SHA khớp.

53 Python tests và230 Java tests đạt;44 integration tests ở schema cô lập dùng
LLM mock. Migration05/06 có rehearsal rollback trước apply. Đã sao lưu và dọn
đúng3 metadata HSG trùng do URL encode dấu ngoặc; raw giữ nguyên. Sáu refresh
cuối0.7.4 đều200/inserted0; HTTP production403/200 đúng quyền. Bằng chứng tại
artifacts/financial-production-followup-20261024. FPT vẫn5/8 khớp bằng chứng,
ba số dư11/1/1 đồng chưa xác minh; không tuyên bố đã xử lý hết chênh lệch.

Chưa bật shared token trên Vercel, chưa deploy Java production, chưa kiểm tải/
backup restore hoặc auth người dùng FE. Không gọi code hiện tại là production-ready.


### 19/11/2026 — Thu thập dữ liệu Local AI qua pipeline thật

- `MarketPriceWorkflowPersistenceService` dùng JDBC batch 100 hàng chỉ khi toàn bộ khoảng daily chưa có dữ liệu. Giữ khóa security, transaction chung, factory metadata/provenance, quy tắc sửa giá/chọn canonical cũ cho khoảng đã có dữ liệu.
- Đã chạy 12 test: `MarketBackfillIsolatedJpaIntegrationTests`, `MarketPriceDailyBackfillTests`, `MarketPricePayloadParserTests`, `MarketPriceWorkflowServiceTests`: 12 pass/0 fail. Integration dùng PostgreSQL schema tạm riêng và provider mock, có lỗi CHECK hàng cuối để chứng minh rollback toàn bộ rồi retry. Không chèn mock vào public.
- Nghiệm thu thật qua Spring manual ingestion → app Python chính → VNDirect → raw validation → exact-version builder: DCM 2021–2026 build 1,69 giây; DGC 1,25 giây. Receipt nằm repo HE_THONG_DATA_TAI_CHINH_TEST/output/local-ai-review/data-20261119. BCTC quý gần nhất AAA/AAM/AAT income/balance đã build, nhưng metadata công bố/scope/vintage vẫn thiếu; không chứng nhận PIT.
- Vercel VNDirect có connection reset; app Python nguyên bản chạy local làm upstream của Spring hoạt động. Các raw OHLC sai vẫn REJECTED, không ép canonical. KBS VNINDEX/VN30 block dài bị Invalid index OHLC range.
- Chưa mở rộng đủ 100 mã. Theo yêu cầu tránh tạo danh mục dư, dừng tạo master mới; helper mặc định không cho tạo master, chỉ thử cửa sổ theo năm trên hai mã đã có master. Xem final coverage/resume report bên thư mục trên; không xóa raw audit hay master hiện hữu.
- Không commit/push/deploy. JAR target đã được dựng runnable lại; bản classifier ingestion dùng cho chạy thử. Các service tạm được runner quản lý và dừng sau mỗi lượt.


### 19/11/2026 — Native CafeF index contract

Java adapter now allows CafeF only for INDEX_OHLCV, routed to `/api/v1/cafef/indices/{symbol}/ohlcv`.
Other CafeF index operations remain rejected. `MarketIndexPayloadParserTests` and
`MarketIndexWorkflowPersistenceTests`: 10 tests passed. A separate classifier `index` JAR
was built to keep the active ingestion JAR unchanged during data acceptance.

Live ingestion uses a separate staging schema first, validates and builds exact versions,
compares source seams, then refetches through a public Spring instance and checks source
content fingerprints before build. Only empty historical/recent ranges are eligible;
known HOSE closures 23–24 January 2018 are excluded even if KBS provides an OHLC-valid bar.
No index rows are copied directly with SQL. Existing public rows are fingerprinted for an
append-only audit. Results/remaining gaps are recorded in the final index collection report
under `HE_THONG_DATA_TAI_CHINH_TEST/output/local-ai-review/index-staging-20261119`.


Index acceptance completed 19/11/2026 22:59:43 ICT: VNINDEX and VN30 each have 2,716
canonical sessions from 2016-01-04 through 2026-11-19. Published 2,910 new rows through 33
staging-matched refetch receipts; all 2,522 prior index rows stayed unchanged. Final checks:
zero duplicate dates, invalid OHLC, missing raw/version, non-ACTIVATED versions, or bars on
the two verified HOSE closure dates. Existing gaps 2021-12-10 and 2023-05-15 in VNINDEX were
filled by validated CafeF single-day requests. Preserve source distinctions: close seams
match, historical VN30 volume across CafeF/KBS does not. Services 8237/8239/8240/8242 stopped.
See `INDEX_COLLECTION_REPORT.md` and `public-index-final-quality.json` in the evidence folder.

## Admin run history — 30/11/2026

Admin run detail links the source run, raw payloads, validation results, data versions and
build runs. New writes and updates are counted from the build run. The target table preview
shows rows currently linked to the version or source payload. Missing historical skip counts
are returned as null. Stock-price builds record skip reasons for each execution path.

Read-only PostgreSQL verification used the VNM build run
`686ee5b8-d459-4fa2-8c4d-ea800bcf8f57`. Its source run stored one raw payload and had six
passing validation results. The activated version currently owns zero rows. The recorded
build counts are 14 processed, zero inserted, zero updated and 14 skipped. No ingestion,
provider call or database write was triggered by this verification.

The Java CI test selection passed Maven verify. The Admin production bundle, 15 frontend
tests and all three browser suites passed with intercepted APIs. Production deployment and
an end-to-end API rerun on the deployed backend remain to be verified after restart.

## 01/12/2026 – Local AI in Admin

Admin uses the authenticated Java endpoints under /api/admin/local-ai for training, job
logs, scheduling, models and explicit publication. Java connects to local-ai-service:8765
over the Python Compose network. The Python deployment creates the shared service-token
file in the server configuration directory. Deploy Python before Java on first setup.
PostgreSQL supplies read-only training snapshots. Local AI retains jobs and models in
its Docker volume. Automatic runs check committed builds every five minutes, coalesce
changes and keep the trained models pending manual publication. The active rankings API
serves previously issued scores for the published model of each frequency.

Local Maven verify passed the CI test selection. The provider and lab tests ran separately.
Python deployment 46667239828 and Java deployment 46668128756 succeeded on the Linux server.
On 1 December the production Admin page submitted manual job `1e2d286aa2db49af`.
It finished at 21:39 Vietnam time and registered three TRAINED models (two monthly, one quarterly).
The initial automatic job `e77b2e1d56fd437e` also completed with three TRAINED models.

The VNM daily price for 30 November was ingested through the Admin workflow. All six
validation rules passed. Build `0a52f884-893f-4c7b-a8a5-e6c24c44c33a` inserted one
market price and activated version `8aa4fe47-81d3-43cf-8f33-748577a5b816`.
The next automatic job `7d3f79155e8d45ce` recorded 4,975 completed batches and the
exact VNM build completion time (14:33:08.185274 UTC). It started at 21:42:55 Vietnam
time after the manual job finished and succeeded at 21:48:28. Its two monthly models
(`ffcd2faa9603477a`, `02105aada4074412`) and quarterly model (`1c1c81ce4dd245ec`)
were all TRAINED in the registry. No publication was requested during verification.

## Local AI model management

Admin > Vận hành AI > Local AI shows development and retrospective metrics for the
selected model, training history and model actions. Java forwards the authenticated
operator name. Publishing selects one model per frequency. Disabling it leaves that
frequency empty. Training and restoring artifacts both leave publication to the operator.
Backup writes a ZIP under the Local AI exports volume (model-backups) and protects the
model and its dependencies during retention cleanup. Restore verifies the saved files
against the registered model and prediction before replacing inactive model files.
This per-model backup uses the existing SQLite registry when restoring through Admin.

Reviewed the local Java consolidation and rank-v3 branches. Main already contains the
statement currency/scale handling, missing-route response and isolated test corrections.
The file-based Local AI preview and Python training scripts stay outside Spring Boot.

Admin now separates LLM and Local AI. Local AI reads the configured variants from
the lab and opens the stored experiment from a model or a pipeline run. Python reads
the original fit audit and grid-search CSVs. New audit entries also record test row
count and the first and last training origins. Earlier experiments retain their
original audit fields. Model selection and the production training schedule are unchanged.

### 01/12/2026 — Bộ mô hình thị trường trên Admin
Java chuyển các yêu cầu /api/admin/local-ai/market-suite tới Local AI qua kết nối nội bộ có xác thực. Nguồn mô hình là model_suite_20261023_v2, gồm tám tác vụ thuộc năm nhóm và một ensemble. Cổng xếp hạng vẫn có lịch sử riêng. Huấn luyện tạo gói nghiên cứu, quản trị viên chọn phiên bản thủ công. Đã chạy chín kiểm thử AdminConsoleHttpTests trên máy phát triển. Kiểm thử này không chứng nhận triển khai trên Linux.

# 30/12/2026 - Java quality gate

See `docs/BACKEND_QUALITY_GATE_20261230.md` for scoped Local AI publication integrity, bounded Python fetches, KBS/CafeF index capability, public OpenAPI/SDK parity, safe test evidence and limitations. The user's pre-existing DTO test change was preserved. No production deployment or business database mutation.

# 30/12/2026 - Conservative observed forecast chronology

The original November stored `forecast_available_at` period-end fallback is historical metadata only, no longer used to select forecast statement inputs. Default observed availability requires statement and item ingestion before cutoff and any known publication before cutoff; strict publication mode additionally requires a known date. Both modes disclaim historical restatement reconstruction and point-in-time training/backtesting. This avoids hidden backdating without disabling current forecasts with unverified publication. Metric catalog reseeding matches calculator units for liabilities/assets and equity/assets (%); no value rewrite. See BACKEND_QUALITY_GATE_20261230.md for tests and limitations.
