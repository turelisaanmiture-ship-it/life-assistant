# Third-party notices

阶段 1 新增的直接依赖与版权声明如下。未修改上游源码；以包管理器引入，版本锁定在 pnpm-lock.yaml。

| Packages | Version | License | Upstream |
| --- | --- | --- | --- |
| @ionic/react, @ionic/react-router, @ionic/core | 8.8.0 | MIT | https://github.com/ionic-team/ionic-framework |
| ionicons | 8.1.0 | MIT | https://github.com/ionic-team/ionicons |
| react-router, react-router-dom | 5.3.4 | MIT | https://github.com/remix-run/react-router |
| @capacitor/app | 8.1.1 | MIT | https://github.com/ionic-team/capacitor-plugins |
| @types/react-router-dom | 5.3.3 | MIT | https://github.com/DefinitelyTyped/DefinitelyTyped |
| @playwright/test | 1.63.0 | Apache-2.0; development only | https://github.com/microsoft/playwright |

## MIT copyright notices

Ionic Framework: Copyright (c) 2015-present Drifty Co.

Ionicons: Copyright (c) 2015-present Ionic (http://ionic.io/).

React Router: Copyright (c) React Training 2015-2019; Copyright (c) Remix Software 2020-2022.

Capacitor App: Copyright 2020-present Ionic (https://ionic.io).

DefinitelyTyped: Copyright (c) Microsoft Corporation.

The following MIT permission and warranty notice applies to each MIT component above:

> Permission is hereby granted, free of charge, to any person obtaining a copy
> of this software and associated documentation files (the "Software"), to deal
> in the Software without restriction, including without limitation the rights
> to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
> copies of the Software, and to permit persons to whom the Software is
> furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in
> all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
> IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
> FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
> AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
> LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
> OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
> THE SOFTWARE.

## Development tooling

Playwright is licensed under Apache License 2.0. Its package includes LICENSE and NOTICE;
it is used for development/CI and is not bundled into the App.
See https://github.com/microsoft/playwright/blob/main/LICENSE and https://github.com/microsoft/playwright/blob/main/NOTICE.

## Release checklist

This is the phase-1 direct-dependency register, not an exhaustive license audit.
Before distribution, retain notices for inherited dependencies (React, Capacitor,
SQLite/SQLCipher, Zod and others) and transitive/bundled components, and generate a
complete SBOM/license inventory from the release lockfile. Do not remove generated
bundle license comments. Upstream licenses remain authoritative.
