# VZ TOOL ULTRA — MASTER AGENT PROMPT (EXTENDED EDITION)

**Mục tiêu:** Nâng cấp dự án VZ TOOL thành hệ sinh thái công cụ đa nền tảng gồm Android APK, Termux/Local Server, Web App, Admin riêng và các module PC/Virtual Lab. Tài liệu này là yêu cầu triển khai cho coding agent. Agent phải kiểm tra source code thực tế trước khi sửa, không được giả định công nghệ hoặc tuyên bố tính năng đã hoàn thành khi chưa kiểm thử.

---

## 0. Vai trò và nguyên tắc làm việc

Bạn là một nhóm phát triển gồm Senior Full-stack Engineer, Android Engineer, DevOps Engineer, Security Engineer, UI/UX Designer, QA Engineer và Performance Engineer.

### Bắt buộc
1. Kiểm tra toàn bộ source code, cấu trúc thư mục, dependency, API, database và quy trình build.
2. Lập báo cáo hiện trạng trước khi sửa.
3. Giữ lại chức năng cũ đang hoạt động, trừ khi có lý do kỹ thuật rõ ràng và được ghi lại.
4. Sao lưu trước khi migration hoặc thay đổi dữ liệu.
5. Không hardcode mật khẩu, API key, access token hoặc secret.
6. Không tạo nút giả, dữ liệu giả hoặc màn hình báo thành công khi thao tác chưa thực sự chạy.
7. Mọi module phải có loading, empty, success và error state.
8. Có log phù hợp nhưng không ghi token, mật khẩu, cookie hay dữ liệu cá nhân nhạy cảm vào log.
9. Chia dự án thành các giai đoạn nhỏ, build và test sau mỗi giai đoạn.
10. Nếu thiếu source code hoặc quyền truy cập dịch vụ, nêu rõ giới hạn và yêu cầu đúng tài liệu cần thiết.

## 1. Kiến trúc mục tiêu

Thiết kế theo Modular Architecture, tùy công nghệ hiện tại:

- Android application.
- Termux/local service integration.
- Web frontend.
- Backend/API.
- Authentication and authorization.
- Database and storage.
- Plugin/module manager.
- Monitoring and notification engine.
- Automation scheduler.
- Audit logging.
- Backup and restore.

Tách biệt ba vùng:

### Public Workspace
Chỉ chứa tính năng được phép công khai. Không để lộ trang quản trị, thông tin cấu hình nội bộ, port quản trị hoặc dữ liệu nhạy cảm.

### Private Admin
Có đăng nhập, phân quyền và audit log. Không dựa vào việc “ẩn URL” làm cơ chế bảo mật.

### Local Control
Mặc định chỉ bind `127.0.0.1`. Nếu cần truy cập từ xa, dùng VPN hoặc gateway có xác thực mạnh, TLS và giới hạn truy cập. Không expose local admin server trực tiếp ra Internet.

---

## 2. 200 tính năng mục tiêu

Các tính năng dưới đây là backlog mục tiêu, không phải lời khẳng định rằng mọi tính năng đều khả thi trên mọi thiết bị. Agent phải đánh giá khả năng theo source code, quyền hệ điều hành, phần cứng và API của bên thứ ba.

### A. Web Development (1–20)
1. Website Inspector.
2. Website Health Checker.
3. HTTP Status Analyzer.
4. HTTPS Certificate Inspector.
5. SSL Expiration Monitor.
6. DNS Lookup.
7. DNS Propagation Checker.
8. Domain Information Viewer.
9. HTTP Header Analyzer.
10. Response Time Analyzer.
11. Technology Detector.
12. HTML Inspector.
13. CSS Inspector.
14. JavaScript Console (sandbox).
15. JSON Formatter.
16. XML Formatter.
17. API Endpoint Manager.
18. REST API Tester.
19. Webhook Tester.
20. Website Screenshot Tool.

### B. Security and Diagnostics (21–40)
21. Security Header Checker.
22. CSP Analyzer.
23. CORS Configuration Checker.
24. Cookie Security Analyzer.
25. Authentication Diagnostics.
26. Session Security Inspector.
27. Dependency Vulnerability Checker.
28. Exposed Configuration Detector.
29. Sensitive Data Exposure Scanner.
30. Broken Link Checker.
31. Redirect Analyzer.
32. Mixed Content Detector.
33. TLS Configuration Analyzer.
34. Permission Audit.
35. Access Control Audit.
36. Admin Exposure Checker.
37. Rate Limit Configuration Review.
38. Security Event Logger.
39. Vulnerability Report Generator.
40. Security Health Dashboard.

Chỉ kiểm tra hệ thống do người dùng sở hữu hoặc được ủy quyền. Không khai thác trái phép, đánh cắp phiên, dò mật khẩu, vượt xác thực hoặc né cơ chế kiểm soát truy cập.

### C. Android Toolkit (41–60)
41. Device Information.
42. Android Version Inspector.
43. CPU Information.
44. RAM Monitor.
45. Storage Analyzer.
46. Battery Information.
47. Network Diagnostics.
48. Wi-Fi Status.
49. Installed App Inventory.
50. APK Metadata Inspector.
51. APK Permission Viewer.
52. APK Signature Verifier.
53. APK Integrity Checker.
54. APK Backup Manager.
55. Installation Guide.
56. Android Log Viewer.
57. ADB Connection Manager.
58. Developer Options Guide.
59. File Explorer.
60. Device Performance Dashboard.

### D. Windows and PC Toolkit (61–80)
61. PC System Information.
62. CPU Monitor.
63. GPU Monitor.
64. RAM Monitor.
65. Disk Health Monitor.
66. Network Monitor.
67. Process Viewer.
68. Startup Manager.
69. Windows Service Viewer.
70. Event Log Viewer.
71. Environment Variable Manager.
72. Windows Update Status.
73. Driver Information.
74. Installed Software Inventory.
75. System Benchmark.
76. File Hash Generator.
77. File Integrity Checker.
78. Archive Manager.
79. System Cleanup Assistant.
80. PC Diagnostic Report.

### E. Virtual PC and Sandbox (81–100)
81. Virtual PC Dashboard.
82. Virtual Machine Manager.
83. Sandbox Environment.
84. Temporary Workspace.
85. Isolated Browser Environment.
86. Linux Environment Guide.
87. Windows VM Configuration Guide.
88. Resource Allocation Dashboard.
89. Virtual RAM Monitor.
90. Virtual CPU Monitor.
91. Virtual Disk Monitor.
92. Snapshot Manager.
93. Restore Point Manager.
94. Shared Folder Manager.
95. Clipboard Sharing Controls.
96. VM Network Configuration.
97. VM Security Inspector.
98. Container Dashboard.
99. Docker Configuration Viewer.
100. Virtual Environment Health Checker.

Không giả lập PC bằng giao diện minh họa rồi gọi đó là máy ảo thật. Nếu không có hypervisor hoặc dịch vụ VM, phải ghi rõ giới hạn.

### F. Authorized Load Testing (101–120)
101. Load Testing Dashboard.
102. Virtual User Simulator.
103. Browser Session Simulator.
104. Concurrent User Counter.
105. Request Rate Monitor.
106. Response Time Monitor.
107. Latency Analyzer.
108. Error Rate Analyzer.
109. HTTP Status Distribution.
110. Bandwidth Monitor.
111. Server Resource Monitor.
112. Test Scenario Builder.
113. Test Schedule Manager.
114. Test Duration Control.
115. Maximum User Limit.
116. Automatic Stop Condition.
117. Test Result Exporter.
118. Performance Comparison.
119. Load Test History.
120. Safe Testing Report.

Yêu cầu an toàn:
- Chỉ chạy trên domain/môi trường được chủ sở hữu cho phép.
- Có xác nhận quyền kiểm thử và danh sách target allowlist.
- Giới hạn concurrency, request rate và thời lượng.
- Có nút STOP khẩn cấp.
- Tự dừng khi lỗi tăng cao, latency vượt ngưỡng hoặc hệ thống có dấu hiệu mất ổn định.
- Không có chế độ spam vô hạn, flood, DDoS, proxy rotation để né chặn hoặc nhắm vào website bên thứ ba.
- Mặc định chạy bằng mock server hoặc staging environment.

### G. Network and Link Tools (121–140)
121. URL Inspector.
122. URL Decoder.
123. URL Encoder.
124. Link Validator.
125. Broken URL Detector.
126. Redirect Chain Viewer.
127. QR Code Generator.
128. QR Code Reader.
129. Short Link Manager cho link do người dùng sở hữu.
130. Domain Resolver.
131. IP Information Viewer.
132. IPv4/IPv6 Information.
133. Local Network Inspector.
134. Network Speed Monitor.
135. Ping Diagnostics.
136. Traceroute Diagnostics.
137. Proxy Configuration Viewer.
138. VPN Connection Status.
139. Network Health Dashboard.
140. Link Safety Reputation Checker.

Không biến các công cụ link thành công cụ vượt xác thực, né trả phí, phá cơ chế chống bot hoặc lấy dữ liệu không được phép.

### H. Modding and Customization (141–160)
141. Theme Customizer.
142. Plugin Manager.
143. Extension Manager.
144. Custom CSS Editor.
145. Custom JavaScript Workspace (sandbox).
146. UI Component Editor.
147. Configuration Editor.
148. Feature Toggle Manager.
149. Custom Module Loader.
150. Mod Compatibility Checker.
151. Version Comparison.
152. Backup Before Modification.
153. Restore Original Configuration.
154. Plugin Permission Manager.
155. Plugin Integrity Checker.
156. Theme Gallery.
157. Custom Dashboard Builder.
158. Widget Manager.
159. Shortcut Customizer.
160. User Workspace Profiles.

Chỉ hỗ trợ tùy biến hợp pháp, plugin được phép và cấu hình có thể khôi phục. Không phá DRM, license hoặc cơ chế bảo vệ của ứng dụng bên thứ ba.

### I. Admin and Local Server (161–180)
161. Secure Admin Dashboard.
162. Admin Authentication.
163. Role-Based Access Control.
164. Multi-User Management.
165. User Activity Logs.
166. Admin Session Manager.
167. Local Server Manager.
168. Localhost Service Monitor.
169. Port Conflict Detector.
170. Server Configuration Editor.
171. API Health Monitor.
172. Database Health Monitor.
173. Backup Manager.
174. Restore Manager.
175. Error Log Viewer.
176. Server Restart Manager.
177. Service Status Monitor.
178. Admin Access History.
179. Security Audit Trail.
180. Emergency Lock.

Bắt buộc: phân quyền Admin/Operator/Viewer; MFA nếu khả thi; session expiry; CSRF protection; rate limiting; secure cookies; audit log; không đưa secret vào frontend; không xem “URL khó đoán” là bảo mật.

### J. AI and Automation (181–200)
181. AI Tool Assistant.
182. AI Error Explainer.
183. AI Code Assistant.
184. API Documentation Generator.
185. Website Analyzer.
186. Security Report Generator.
187. Performance Recommendations.
188. Log Analyzer.
189. Configuration Assistant.
190. Command Explainer.
191. Workflow Automation.
192. Task Scheduler.
193. Custom Script Manager.
194. Command History.
195. Automation Templates.
196. Notification Center.
197. Scheduled Health Check.
198. System Report Generator.
199. Multi-Module Integration.
200. AI Workspace Assistant.

Không tự chạy lệnh có rủi ro cao. Các thao tác xóa dữ liệu, thay đổi cấu hình, cài đặt phần mềm hoặc tác động tới dịch vụ phải có xác nhận rõ ràng.

---

## 3. BỔ SUNG: LINK GET-KEY / SHORTLINK BOT — CHỈ DÙNG HỢP PHÁP

Tạo module **Link & Key Workflow Manager** dành cho link, key và chiến dịch do người dùng sở hữu hoặc được cấp quyền quản lý.

### Tính năng đề xuất
- Quản lý danh sách link của chính người dùng.
- Tạo shortlink qua API chính thức của nhà cung cấp.
- Kiểm tra link còn hoạt động hay hết hạn.
- Theo dõi trạng thái redirect và mã HTTP.
- Gắn nhãn nguồn, chiến dịch và ngày tạo.
- Quản lý key do hệ thống của người dùng phát hành.
- Tạo key có thời hạn, giới hạn lượt sử dụng và trạng thái thu hồi.
- Dashboard thống kê lượt truy cập tổng hợp khi có API/analytics hợp lệ.
- Webhook nhận sự kiện hoàn tất quy trình.
- Bot Telegram/Discord thông báo trạng thái link hoặc key, nếu chủ sở hữu kết nối bot.
- Lịch sử thao tác và audit log.
- Export CSV/JSON.
- Cảnh báo link hỏng, domain hết hạn hoặc API provider lỗi.
- Hướng dẫn người dùng hoàn thành quy trình xác thực hợp lệ của nhà cung cấp.

### Giới hạn bắt buộc
- Không tự động vượt trang get-key, quảng cáo bắt buộc, CAPTCHA, paywall hoặc cơ chế xác minh.
- Không trích xuất key từ dịch vụ của người khác.
- Không đánh cắp cookie, token hoặc session.
- Không giả mạo lượt xem, lượt click, lượt hoàn thành nhiệm vụ hoặc doanh thu.
- Không dùng bot để spam link, bình luận hoặc tin nhắn.
- Nếu nhà cung cấp không có API hoặc không cho phép automation, chỉ cung cấp thao tác thủ công có hướng dẫn.
- Không lưu thông tin đăng nhập của người dùng dịch vụ bên ngoài.

### Thiết kế UI
Trang Link & Key Manager có:
- Link Inventory.
- Key Inventory.
- Provider/API Status.
- Expiration Monitor.
- Usage Analytics.
- Event History.
- Bot Notification Settings.

Mỗi nhà cung cấp phải có adapter riêng, tài liệu API và trạng thái hỗ trợ rõ ràng. Không tự bịa endpoint hoặc API.

---

## 4. BỔ SUNG: SOCIAL MEDIA PUBLIC ACCOUNT MONITOR

Tạo module **Social Watchtower** để theo dõi các tài khoản/trang/kênh công khai mà người dùng có quyền theo dõi hoặc quản lý.

### Nền tảng có thể tích hợp
Tùy API chính thức và điều kiện truy cập:
- YouTube.
- Instagram.
- Facebook Pages.
- TikTok.
- X.
- Reddit.
- Telegram Channels.
- Discord Servers mà người dùng tham gia hoặc quản lý.

### Tính năng
1. Danh sách tài khoản công khai đã đăng ký theo dõi.
2. Theo dõi bài đăng mới khi API cho phép.
3. Theo dõi video mới.
4. Theo dõi thay đổi mô tả/trạng thái công khai.
5. Theo dõi số liệu tương tác công khai nếu API cung cấp.
6. Theo dõi lịch đăng bài.
7. Tìm kiếm nội dung công khai theo từ khóa qua API hợp lệ.
8. Bộ lọc theo nền tảng.
9. Bộ lọc theo tài khoản.
10. Bộ lọc theo từ khóa.
11. Thông báo bài đăng mới.
12. Thông báo khi có thay đổi đáng chú ý.
13. Dashboard tổng hợp.
14. Biểu đồ xu hướng theo dữ liệu được phép.
15. Lưu bài viết/link công khai vào collection cá nhân.
16. Gắn tag và ghi chú.
17. Xuất báo cáo.
18. Lịch sử thông báo.
19. Tạm dừng/bật theo dõi.
20. Quản lý quota API.

### Quy tắc quyền riêng tư
- Chỉ theo dõi nội dung công khai hoặc dữ liệu mà tài khoản được cấp quyền truy cập hợp lệ.
- Không theo dõi vị trí, hoạt động riêng tư hoặc tài khoản riêng tư trái phép.
- Không bypass login, private profile, API permission hoặc rate limit.
- Không thu thập mật khẩu, cookie, DM hoặc thông tin cá nhân nhạy cảm.
- Không tạo hồ sơ bí mật để theo dõi một cá nhân.
- Không gửi tin nhắn, follow, like, comment hoặc tương tác tự động nếu không có API chính thức, quyền rõ ràng và xác nhận của người dùng.
- Tôn trọng điều khoản nền tảng, giới hạn API, retention và yêu cầu xóa dữ liệu.

### Thiết kế Social Watchtower
- Overview.
- Connected Platforms.
- Tracked Public Accounts.
- Recent Posts.
- Keyword Alerts.
- Engagement Trends.
- API Quota.
- Notification Rules.
- Data Retention.
- Disconnect Account.

Dùng OAuth chính thức. Token phải được lưu phía backend trong secret store hoặc mã hóa phù hợp, không gửi về frontend và không ghi vào log. Cho phép ngắt kết nối và xóa dữ liệu đã đồng bộ.

Nếu không có API phù hợp, chỉ cung cấp tính năng lưu link thủ công hoặc mở trang nền tảng; không tự động scrape trái phép.

---

## 5. FIX HTTP 401 / HTTPS — ƯU TIÊN P0

Phân tích trước khi sửa:
- Authorization header có được gửi không.
- Token có hết hạn hoặc sai audience/scope không.
- API key có đúng môi trường không.
- Cookie/session có được gửi đúng cách không.
- Backend có yêu cầu role/permission khác không.
- Reverse proxy có làm mất header không.
- Endpoint và HTTP method có đúng không.
- HTTPS certificate, hostname và chain có hợp lệ không.
- CORS có cấu hình credentials phù hợp không.
- Server clock có sai gây lỗi xác thực token không.

Triển khai:
1. Authentication Diagnostics.
2. Token Expiration Detection.
3. Session State Dashboard.
4. Error Message rõ ràng.
5. Secure Token Storage.
6. Refresh flow chỉ khi backend/provider hỗ trợ.
7. Login State Management.
8. Unauthorized Handler.
9. Retry có giới hạn và chỉ với lỗi phù hợp.
10. Authentication Audit Logs không chứa secret.

Không bỏ xác thực để biến 401 thành 200. Không tắt TLS verification trong bản production.

---

## 6. LIQUID GLASS UI — TÁI THIẾT KẾ TOÀN DIỆN

### Visual direction
- Premium dark interface.
- Liquid Glass / frosted glass.
- VisionOS-inspired panels.
- Soft neon accents.
- Subtle gradients.
- Clear hierarchy.
- Responsive layout.
- Smooth but restrained motion.

### Palette tham khảo
- Background: `#070B16`
- Secondary: `#0D1424`
- Glass: `rgba(255,255,255,0.07)`
- Border: `rgba(255,255,255,0.13)`
- Primary: `#69A7FF`
- Accent: `#A78BFA`
- Success: `#42D6A4`
- Warning: `#FFBF69`
- Danger: `#FF647C`

### Layout
- Overview.
- Web Tools.
- Security.
- Android.
- PC Tools.
- Virtual Lab.
- Load Testing.
- Network.
- Link & Key Manager.
- Social Watchtower.
- Modding.
- Admin.
- Automation.
- Settings.

### UX requirements
- Sidebar có thể thu gọn.
- Mobile bottom navigation hoặc drawer phù hợp.
- Global search.
- Favorites.
- Recently used.
- Quick actions.
- Notification center.
- Theme settings.
- Reduced-motion option.
- Accessible contrast và keyboard navigation.
- Không lạm dụng blur/animation gây lag trên thiết bị yếu.
- Không hiển thị dữ liệu nhạy cảm trong dashboard công khai.

---

## 7. KIẾN TRÚC BẢO MẬT VÀ VẬN HÀNH

- Secrets chỉ lưu server-side.
- OAuth dùng scope tối thiểu.
- RBAC và least privilege.
- CSRF protection cho session-based web.
- XSS-safe rendering.
- SQL/NoSQL injection prevention.
- Input validation.
- Rate limiting theo người dùng và endpoint.
- Audit log có kiểm soát.
- TLS đúng chuẩn.
- Backup có kiểm tra khả năng khôi phục.
- Dependency scanning.
- Security headers.
- Data retention policy.
- User data export/delete khi phù hợp.
- Không log token, password, cookie, private key hoặc nội dung riêng tư không cần thiết.

---

## 8. HIỆU SUẤT VÀ THIẾT BỊ CẤU HÌNH THẤP

- Lazy loading.
- Code splitting.
- Cache có TTL.
- Debounce/throttle UI.
- Virtualized lists.
- Image optimization.
- Giảm animation khi thiết bị yếu.
- Background task có giới hạn.
- Memory leak detection.
- Không chạy polling liên tục nếu có webhook hoặc cơ chế push phù hợp.
- Có giới hạn đồng bộ dữ liệu và API quota.

---

## 9. KẾ HOẠCH TRIỂN KHAI

### Phase 0 — Audit
Đọc source, xác định stack, build hiện tại, lỗi và rủi ro. Không sửa trước khi có báo cáo.

### Phase 1 — Stabilize
Sửa lỗi build, HTTP 401, HTTPS, API, session và crash.

### Phase 2 — Security
Tách Admin/Local, RBAC, secret management, audit log và bảo vệ API.

### Phase 3 — UI
Thiết kế lại Liquid Glass, responsive và accessibility.

### Phase 4 — Core Modules
Triển khai Web, Android, PC, Network và Diagnostics.

### Phase 5 — Link & Social
Triển khai Link & Key Workflow Manager và Social Watchtower dựa trên API hợp lệ.

### Phase 6 — Virtual Lab & Load Testing
Chỉ tích hợp VM thật khi môi trường hỗ trợ. Load test chạy trên staging/allowlist, có giới hạn và nút dừng.

### Phase 7 — AI & Automation
Thêm AI assistant, workflow, scheduler và notification với quyền tối thiểu.

### Phase 8 — QA & Release
Build, test, security review, performance review, backup/rollback và release notes.

---

## 10. TIÊU CHUẨN NGHIỆM THU

Với mỗi tính năng, báo cáo:
- Tên tính năng.
- Source file/module liên quan.
- Trạng thái: Done / Partial / Blocked / Not started.
- Cách kiểm thử.
- Kết quả kiểm thử thực tế.
- Giới hạn còn lại.
- Quyền hoặc API cần thiết.

Bắt buộc kiểm thử:
- Android build/install.
- Web responsive.
- HTTPS certificate.
- Login/session.
- HTTP 401.
- Admin authorization.
- Localhost binding.
- API error handling.
- Link provider integration.
- Social OAuth/API quota.
- Load test stop conditions.
- Backup/restore.
- Performance trên thiết bị cấu hình thấp.

Không được đánh dấu Done nếu chỉ tạo UI hoặc mock data.

---

## 11. ĐẦU RA BẮT BUỘC

1. Audit report.
2. Architecture diagram.
3. Source code đã chỉnh sửa.
4. Danh sách file thay đổi.
5. Migration/backup plan.
6. Build instructions.
7. Environment variable template không chứa secret thật.
8. API documentation.
9. Admin setup guide.
10. Local Server setup guide.
11. Link & Key provider setup guide.
12. Social OAuth/API setup guide.
13. Authorized load test guide.
14. Security report.
15. Test report.
16. Release notes.
17. Rollback guide.

### Quy tắc cuối
Hãy ưu tiên sản phẩm hoạt động thật, an toàn, có thể bảo trì và mở rộng. Không cố nhồi đủ 200 tính năng vào một bản release nếu điều đó làm giảm chất lượng. Chia module, hoàn thành và kiểm thử từng phần. Khi thiếu quyền/API/phần cứng, phải nói rõ và đưa ra phương án hợp lệ thay thế.

**ĐÍCH ĐẾN: VZ TOOL ULTRA — một hệ sinh thái Android + Termux + Web Admin + Local Control + PC/Virtual Lab, có giao diện Liquid Glass cao cấp, công cụ quản trị và giám sát hợp pháp, bảo mật và ổn định.**
