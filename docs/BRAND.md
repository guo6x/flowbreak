# 品牌与界面设计参考

本文供维护界面和品牌资产的开发者使用，不定义保护规则。产品行为仍以 [PRODUCT.md](PRODUCT.md) 为准。

## 核心表达

**FlowBreak · 给注意力，留一点空白。**

视觉语气是安静、可信、不过度催促。使用温暖的浅色底、森林绿与柔和蓝，不用高分、排行榜或未经验证的健康结论制造压力。时间、状态与下一步操作优先于装饰和反馈收集。

## 标志

![FlowBreak 标志](../app/src/assets/icon.svg)

两片错开的流动叶形，在中间形成一段“暂停”的留白。深绿承托米白与浅绿，保留单色和小尺寸下的基本辨识度；不依赖文字、渐变、细线或外部字体。

- 唯一可编辑图形源：`app/src/assets/icon.svg`，矢量 `viewBox="0 0 64 64"`。
- React 入口：`app/src/components/Brand.tsx`；标志与文字组合使用 `Brand`，纯装饰标志使用 `BrandMark`。
- 浏览器、Android 各密度启动器、圆形图标、adaptive foreground、单色主题图标、状态栏小图标和启动图由同一源派生。 系统通知使用紧凑的单色双叶图形 `ic_stat_flowbreak`。 启动页用一份带留白的方形矢量 `ic_splash_flowbreak`，避免在系统方形图标位中拉伸整屏位图。
- 原生首页使用圆形标志、山景和浅绿底色。正在提醒、保护或等待休息确认时，优先展示真实状态。设置与本机记录复用相同卡片和按钮样式。计时数字等宽。「更多功能与备份」先说明网页内核和系统流量，优先提供「留在首页」。准备过程中可以返回，切换窗口时沿用原生标志。
- 不直接编辑派生 PNG / XML。修改源之后，在 `app/` 执行：

```bash
npm run brand:generate
npm run test:brand
```

生成器位于 `app/scripts/generate-brand-assets.mjs`。验证包括矢量/XML 一致性与 PNG 像素一致性，不依赖压缩器在不同系统上产生完全相同的字节。

## 商店图片

在 `app/` 完成 `npm ci`、`npm run build` 和 Playwright Chromium 安装，系统需有中文字体。回到仓库根执行 `node tools/render-store-art.mjs`。脚本复用同一标志和休息页森林插画，在 `.tmp/store-art/` 生成两份中文草稿。

- `icon-512.png` 为 sRGB、512 × 512、32 位 PNG。使用铺满画布的品牌绿，保留页面和启动器图标各自的圆角，商店图交给 Google Play 自行裁切。
- `feature-1024x500.png` 为 1024 × 500、24 位 RGB PNG。辅助文字放在左侧深色区，太阳与森林主体在右侧。查看成品，确认中文没有变成缺字方块。

应用截图应直接取自对应渠道和版本。保持临时授权、模拟器结果和正式发布的区别。详见[商店材料草稿](compliance/STORE_CONTENT_DRAFT.md)和 [Google Play 图标规范](https://developer.android.com/distribute/google-play/resources/icon-design-specifications)。

## 颜色与排版

| 用途 | 颜色 |
| ---- | ---- |
| 主操作 / 强调 | `#247353` |
| 深绿 / 品牌底色 | `#1C5943` |
| 次要信息 / 辅助操作 | `#367C98` |
| 提醒 / 暖色强调 | `#A36519` |
| 错误 / 不可撤销操作 | `#BF4545` |
| 页面背景 | `#F4F7F3` |
| 正文 / 次要文字 | `#1E3328` / `#627168` |

界面 token 的实现源在 `app/src/App.css`；Android 资源颜色在 `app/android/app/src/main/res/values/colors.xml`。变更时共同检查文字对比度，不能只改主色。

使用本地系统字体栈，包含常见中文系统字体，不加载 Google Fonts 或远程字体。正文基础字号为 16px；说明文字和数字按信息层级调整。卡片使用轻描边与克制阴影，不依赖大片阴影分层。

## 页面约定

- 页面从小屏开始设计，宽屏主内容保持居中的阅读列。底部导航与固定保存条必须与主内容列对齐。
- 关键按钮至少提供约 44px 的触控区域；选择项提供 `aria-pressed`，仅图标按钮要有可访问名称。
- 完成、提前退出、清除等动作要说明后果。破坏性确认优先聚焦安全选项，取消后返回原入口。
- 休息页、首次引导、首页和偏好页通过 `app/src/components/Landscape.tsx` 加载本地插画。矢量图源在 `app/scripts/landscapes.tsx`。构建时用 Sharp 生成 1440 × 720 的无损 WebP 和 560 × 280 的缩略图。开发服务器沿用同一套渲染，应用内无需联网。森林、海洋、山脉、花园与日落共用主题定义，预览保留太阳和各自的主体。倒计时与主要操作必须在插画上清晰可读。
- 响应系统减少动态效果设置；网页允许缩放，不限制用户用放大来阅读。
- 空、加载、失败、不可验证必须分别表达。网页预览不显示虚构的 Android 保护成功。

逐页检查方法与验证边界见 [TESTING.md](TESTING.md)；用户操作说明见 [USER_GUIDE.md](USER_GUIDE.md)。
