import {ApplicationConfig, importProvidersFrom, isDevMode} from '@angular/core';
import {provideRouter, RouteReuseStrategy} from '@angular/router';
import {TabReuseStrategy} from './layout/route-tabs/tab-reuse.strategy';

import {routes} from './app.routes';
import {provideAnimationsAsync} from '@angular/platform-browser/animations/async';
import {provideNzI18n, zh_CN} from 'ng-zorro-antd/i18n';
import {registerLocaleData} from '@angular/common';
import zh from '@angular/common/locales/zh';
import {FormsModule} from '@angular/forms';
import {provideHttpClient, withInterceptors, withXhr} from '@angular/common/http';
import {authInterceptor} from "./shared/auth/auth-interceptor-fn";

registerLocaleData(zh);

import { IconDefinition } from '@ant-design/icons-angular';

// 引入全部的图标，不推荐 ❌
import * as AllIcons from '@ant-design/icons-angular/icons';
import {provideNzIcons} from "ng-zorro-antd/icon";
import {provideEffects} from '@ngrx/effects';
import {provideRouterStore} from '@ngrx/router-store';
import {provideStoreDevtools} from '@ngrx/store-devtools';
import {provideStore} from "@ngrx/store";
import {AuthEffects} from "./store/auth/auth.effect";
import {authReducer} from "./store/auth/auth.reducer";
import {reducer} from "./store/counter/counter.reducer";
import {provideNzDateFnsAdapter} from "ng-zorro-antd/core/time";
import {zhCN} from "date-fns/locale";

const antDesignIcons = AllIcons as {
    [key: string]: IconDefinition;
};
const icons: IconDefinition[] = Object.keys(antDesignIcons).map(key => antDesignIcons[key])

export const appConfig: ApplicationConfig = {
    providers: [
        // 路由配置 总入口
        provideRouter(routes),

        // Router 通过 RouteReuseStrategy 存取页面，标签栏通过 TabReuseStrategy 关闭页面。
        // useExisting 让两个注入入口指向同一实例，确保关闭标签时能找到 Router 缓存的页面。
        {provide: RouteReuseStrategy, useExisting: TabReuseStrategy},
        provideAnimationsAsync(),
        provideNzI18n(zh_CN),
        provideNzDateFnsAdapter({
            locale: zhCN,
            firstDayOfWeek: 1
        }),
        importProvidersFrom(FormsModule),
        provideAnimationsAsync(),
        // 拦截器配置 总入口
        provideHttpClient(withXhr(), withInterceptors([authInterceptor])),
        provideNzIcons(icons),
        // 状态管理
        provideEffects(AuthEffects),
        provideRouterStore(),
        provideStore({
            counter: reducer,
            auth: authReducer
        }),
        provideStoreDevtools({maxAge: 25, logOnly: !isDevMode()})
    ]
};
