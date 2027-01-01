import {afterRenderEffect, Component, computed, ElementRef, inject, input, OnDestroy, signal} from '@angular/core';
import {CdkContextMenuTrigger, CdkMenu, CdkMenuItem} from '@angular/cdk/menu';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {ActivatedRoute, NavigationEnd, Route, Router, RouterLink, UrlTree} from '@angular/router';
import {filter} from 'rxjs';
import {NzIconDirective} from 'ng-zorro-antd/icon';
import {SystemMenu} from '../system-menu';
import {TabReuseStrategy} from './tab-reuse.strategy';

/** 标签栏只记录页面的导航信息，页面组件实例交给 TabReuseStrategy 管理。 */
interface PageTab {
    /** 同一条路由配置对应一个标签，用对象引用判断是否已经打开。 */
    route: Route;
    /** 用于匹配左侧菜单的路径，例如 admin/user，不带查询参数和片段。 */
    path: string;
    /** 最近一次访问的完整地址，例如 /admin/user?page=2#detail，切换回来时使用。 */
    url: UrlTree;
    /** 路由 data.tab 提供的备用标题，优先显示左侧菜单中的名称。 */
    title: string;
}

/**
 * 左侧菜单、标签链接和浏览器前进后退都会触发路由导航。
 * 统一在导航成功后同步标签栏，避免为每种入口各写一套打开和选中逻辑。
 */
@Component({
    selector: 'app-route-tabs',
    imports: [RouterLink, NzIconDirective, CdkContextMenuTrigger, CdkMenu, CdkMenuItem],
    templateUrl: './route-tabs.component.html',
    styleUrl: './route-tabs.component.less'
})
export class RouteTabsComponent implements OnDestroy {
    readonly menus = input.required<SystemMenu[]>();
    private readonly router = inject(Router);
    private readonly layout = inject(ActivatedRoute);
    private readonly cache = inject(TabReuseStrategy);
    private readonly host = inject(ElementRef<HTMLElement>);

    /** 界面从左到右的显示顺序。切换到已有标签时，标签位置保持不变。 */
    readonly tabs = signal<PageTab[]>([]);

    /** 当前高亮的路由。根路径没有对应的业务标签，取值为 null。 */
    readonly active = signal<Route | null>(null);

    /**
     * 按最近访问时间从新到旧排列，每个标签只出现一次。
     * 例如依次访问 A → B → C → A，界面仍显示 [A, B, C]，这里记录 [A, C, B]。
     * 此时关闭 A 应回到 C，不能直接按界面位置选择 A 右侧的 B。
     */
    private recent: PageTab[] = [];

    /**
     * 把多级菜单整理成按路径查找的索引，让标签和侧栏共用标题、图标。
     * computed 会在菜单数据变化后重新计算，切换标签时无需反复遍历整棵菜单树。
     */
    readonly menuByPath = computed(() => {
        const index = new Map<string, SystemMenu>();
        const visit = (menus: SystemMenu[]) => {
            for (const menu of menus) {
                if (menu.path) {
                    index.set(menu.path.replace(/^\//, ''), menu);
                }
                if (menu.children) {
                    visit(menu.children);
                }
            }
        };
        visit(this.menus());
        return index;
    });

    constructor() {

        // 直接通过地址栏打开业务页面时，先根据当前路由快照生成标签。
        this.syncPage();

        // 后续只处理成功的导航。若权限守卫拦截跳转，当前标签和访问顺序都保持不变。
        this.router.events.pipe(
            filter(event => event instanceof NavigationEnd),
            takeUntilDestroyed()
        ).subscribe(() => this.syncPage());

        // 等模板更新完高亮样式后再定位当前标签，避免标签栏溢出时选中的标签留在可视区外。
        afterRenderEffect(() => {
            if (this.active()) {
                this.host.nativeElement.querySelector('.active')?.scrollIntoView({block: 'nearest', inline: 'nearest'});
            }
        });
    }

    /** 从当前路由读取页面信息，分别更新高亮项、显示顺序和最近访问顺序。 */
    private syncPage(): void {

        // 标签栏位于布局组件内，注入的是布局路由。沿子路由向下找到实际页面。
        // 例如 /admin/user 对应的层级为 布局 → admin（懒加载）→ user（用户管理）。
        let page = this.layout.snapshot;
        while (page.firstChild) {
            page = page.firstChild;
        }
        const route = page.routeConfig;
        const title = route?.data?.['tab'];

        // 进入没有配置标签的页面时只取消高亮，保留之前打开的标签。
        if (!route || !title) {
            this.active.set(null);
            return;
        }

        // 叶子路由只包含自身的路径段，需要拼上所有父级路径才能匹配菜单中的 admin/user。
        const tab = {
            route, title,
            path: page.pathFromRoot.flatMap(node => node.url.map(segment => segment.path)).join('/'),
            url: this.router.parseUrl(this.router.url)
        };
        this.active.set(route);

        // 已打开的标签原位更新完整地址，确保下次切回时使用最新的查询参数。新标签追加在末尾。
        this.tabs.update(tabs => tabs.some(t => t.route === route)
            ? tabs.map(t => t.route === route ? tab : t)
            : [...tabs, tab]);

        // 去掉这条路由的旧记录，再把本次访问放到最前面。
        this.recent = [tab, ...this.recent.filter(t => t.route !== route)];
    }

    /** 右键点击的标签可能在后台。按标签栏的显示顺序确定关闭范围，不改变访问顺序。 */
    async close(tab: PageTab, scope: 'single' | 'others' | 'right' = 'single'): Promise<void> {
        const tabs = this.tabs();

        // 导航可能更新标签对象。用稳定的路由配置定位，若菜单对应的标签已关闭则忽略操作。
        const index = tabs.findIndex(t => t.route === tab.route);
        if (index < 0) {
            return;
        }

        switch (scope) {
            case 'others':
                return this.closeTabs(tabs.filter(t => t.route !== tab.route));
            case 'right':
                return this.closeTabs(tabs.slice(index + 1));
            case 'single':
                return this.closeTabs([tab]);
        }
    }

    /**
     * 后台页已在缓存中，可以直接清理。当前页仍挂在路由出口上，必须先切换到其他页面，
     * 等 Router 把原页面交给 TabReuseStrategy.store 后，才能通过 cache.close 销毁它。
     * 批量关闭只导航一次，避免依次激活本轮即将关闭的页面。
     */
    private async closeTabs(targets: PageTab[]): Promise<void> {
        const closing = new Set(targets.map(t => t.route));
        const keep = (tab: PageTab) => !closing.has(tab.route);
        const current = this.active();
        if (current && closing.has(current)) {

            // 在保留的标签中找最近访问的页面。没有其他标签时回到根路径。
            const next = this.recent.find(keep);

            // 替换当前浏览器历史记录，避免关闭操作本身又新增一条历史记录。
            const navigated = await this.router.navigateByUrl(next?.url ?? '/', {replaceUrl: true});

            // NavigationEnd 会更新 active。若导航取消或重定向到了待关闭页，整批标签都保留。
            const active = this.active();
            if (!navigated || (active && closing.has(active))) {
                return;
            }
        }

        // 同步移除访问记录、可见标签和缓存实例，避免下次关闭其他标签时又回到已关闭的页面。
        this.recent = this.recent.filter(keep);
        this.tabs.update(tabs => tabs.filter(keep));
        for (const route of closing) {
            this.cache.close(route);
        }
    }

    /** 退出登录等操作会销毁整个布局，此时也要释放应用级复用策略持有的后台页面。 */
    ngOnDestroy(): void {
        this.cache.clear();
    }
}
