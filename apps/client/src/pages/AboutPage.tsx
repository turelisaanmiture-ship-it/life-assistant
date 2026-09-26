import { Page } from "../shared/Page.js";
import packageMetadata from "../../package.json" with { type: "json" };

export function AboutPage() {
  return <Page title="关于" backHref="/profile" contentClassName="info-page">
    <section className="about-card surface">
      <div className="app-mark" aria-hidden="true">生</div>
      <h1>生活小助手</h1>
      <p>把账目和生活片段，安静地留在自己的设备里。</p>
      <dl>
        <div><dt>当前版本</dt><dd>{packageMetadata.version}</dd></div>
        <div><dt>数据模式</dt><dd>本地优先</dd></div>
        <div><dt>当前阶段</dt><dd>体重记录与变化</dd></div>
      </dl>
    </section>
  </Page>;
}
