import { Capacitor } from "@capacitor/core";
import { Page } from "../shared/Page.js";

export function PrivacyPage() {
  const native = Capacitor.isNativePlatform();
  return <Page title="数据与隐私" backHref="/profile" contentClassName="info-page">
    <section className="surface prose-card">
      <h2>数据默认留在你的设备</h2>
      <p>{native ? "账目和随手记保存在本机 SQLCipher 加密数据库中。" : "账目和随手记保存在当前浏览器的 IndexedDB 中；浏览器版本不提供数据库加密。"}</p>
      <h2>没有账号和云同步</h2>
      <p>当前版本不要求登录，也不会把记录同步到服务器。卸载应用或清除应用数据前，请先创建加密备份。</p>
      <h2>AI 尚未连接</h2>
      <p>管家页面目前不会连接模型，也不会上传你的记录。未来启用联网能力前，会明确展示发送范围并征得许可。</p>
      <h2>备份由密码保护</h2>
      <p>备份密码只在本机用于加密或解密，不会保存或上传，也无法找回。恢复前会先创建当前数据的安全快照。</p>
    </section>
  </Page>;
}
