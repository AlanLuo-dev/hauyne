import {afterRenderEffect, Component, computed, ElementRef, inject, input, OnDestroy, signal} from '@angular/core';
import {takeUntilDestroyed} from '@angular/core/rxjs-interop';
import {ActivatedRoute, NavigationEnd, Route, Router, RouterLink, UrlTree} from '@angular/router';
import {filter} from 'rxjs';
import {NzIconDirective} from 'ng-zorro-antd/icon';
import {SystemMenu} from '../system-menu';
import {TabReuseStrategy} from './tab-reuse.strategy';

interface PageTab {
    route: Route;
    path: string;
    url: UrlTree;
    title: string;
}

@Component({
    selector: 'app-route-tabs',
    imports: [RouterLink, NzIconDirective],
    templateUrl: './route-tabs.component.html',
    styleUrl: './route-tabs.component.less'
})
export class RouteTabsComponent implements OnDestroy {
    readonly menus = input.required<SystemMenu[]>();
    private readonly router = inject(Router);
    private readonly layout = inject(ActivatedRoute);
    private readonly cache = inject(TabReuseStrategy);
    private readonly host = inject(ElementRef<HTMLElement>);

    // 标签按打开顺序排列，访问顺序单独维护，切换标签时不改变位置。
    readonly tabs = signal<PageTab[]>([]);
    readonly active = signal<Route | null>(null);
    private recent: PageTab[] = [];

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
        this.syncPage();
        this.router.events.pipe(
            filter(event => event instanceof NavigationEnd),
            takeUntilDestroyed()
        ).subscribe(() => this.syncPage());

        afterRenderEffect(() => {
            if (this.active()) {
                this.host.nativeElement.querySelector('.active')?.scrollIntoView({block: 'nearest', inline: 'nearest'});
            }
        });
    }

    private syncPage(): void {
        let page = this.layout.snapshot;
        while (page.firstChild) {
            page = page.firstChild;
        }
        const route = page.routeConfig;
        const title = route?.data?.['tab'];
        if (!route || !title) {
            this.active.set(null);
            return;
        }

        const tab = {
            route, title,
            path: page.pathFromRoot.flatMap(node => node.url.map(segment => segment.path)).join('/'),
            url: this.router.parseUrl(this.router.url)
        };
        this.active.set(route);
        this.tabs.update(tabs => tabs.some(t => t.route === route)
            ? tabs.map(t => t.route === route ? tab : t)
            : [...tabs, tab]);
        this.recent = [tab, ...this.recent.filter(t => t.route !== route)];
    }

    async close(tab: PageTab): Promise<void> {
        if (this.active() === tab.route) {
            const next = this.recent.find(t => t.route !== tab.route);

            // 守卫拒绝或导航取消时保留原标签和页面状态。
            const navigated = await this.router.navigateByUrl(next?.url ?? '/', {replaceUrl: true});
            if (!navigated || this.active() === tab.route) {
                return;
            }
        }
        this.recent = this.recent.filter(t => t.route !== tab.route);
        this.tabs.update(tabs => tabs.filter(t => t.route !== tab.route));
        this.cache.close(tab.route);
    }

    ngOnDestroy(): void {
        this.cache.clear();
    }
}
