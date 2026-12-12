MIMICHAT ULTIMATE 2.0.0
Minecraft 1.21.1 | Fabric | Java 21

ĐÂY LÀ BẢN GỘP
- MimiChat (Mod-Bo): hội thoại từ tài nguyên mcfriend, WheelAsk/WheelPick, tác vụ và dẫn đường.
- MimiChat Natural (Mod-Borya-V3): trí nhớ JSON, quan hệ, tâm trạng, nhật ký ngày/biome và hội thoại tự nhiên.
- BoryaTaskController: quản lý FOLLOW/GUIDE/WORK ở phía server.
- Một luồng chat trung tâm: Natural xử lý trước, câu chưa xử lý mới chuyển cho MimiChat; không còn PhaseOrdering giữa hai mod.
- BoryaShelterMixin: khi trời mưa, tạm bỏ qua Shelter.tick của mcfriend nếu Borya đang có lệnh FOLLOW/GUIDE/WORK chủ động.

CÁCH BUILD
1. Tạo repository GitHub mới, ví dụ MimiChat-Ultimate.
2. Giải nén ZIP và tải TOÀN BỘ NỘI DUNG bên trong thư mục MimiChat-Ultimate lên thư mục gốc repository.
3. Push lên nhánh main/master hoặc mở Actions và chạy workflow Build MimiChat Ultimate.
4. Tải artifact MimiChat-Ultimate-2.0.0. File runtime dự kiến: mimichat-ultimate-2.0.0.jar.

MÔI TRƯỜNG
- Java 21
- Minecraft 1.21.1
- Fabric Loader 0.17.2 trở lên
- Fabric API cho 1.21.1
- mcfriend 1.5.1 trở lên

LƯU Ý
- Xóa hai JAR addon cũ mimi-chat-addon và mimichat-natural trước khi cài JAR mới để tránh đăng ký chat trùng.
- Không xóa mod gốc mcfriend. JAR mới là addon phụ thuộc mcfriend, không nhúng mcfriend vào trong.
- Bộ nhớ lưu tại config/mimichat-borya-memory.json.
- Lệnh WORK giữ quyền ưu tiên tối đa 120 giây; FOLLOW/GUIDE duy trì đến khi dừng, hoàn thành hoặc phiên bị hủy.
- Mixin chỉ vô hiệu hóa Shelter.tick khi đang mưa và có lệnh chủ động. Không tắt toàn bộ AI của Borya.

GOOGLE MAVEN CENTRAL MIRROR
https://maven-central.storage-download.googleapis.com/maven2/
Đã đặt ở vị trí đầu tiên trong repositories của build.gradle và pluginManagement repositories của settings.gradle.

Do môi trường tạo ZIP hiện tại không có kết nối DNS tới máy chủ Gradle, bản ZIP đã được kiểm tra cấu trúc/JSON và mã nguồn ở mức tĩnh nhưng chưa thể xác nhận build Gradle thực tế tại đây. GitHub Actions sẽ thực hiện bước biên dịch đầy đủ sau khi bạn push repository.
