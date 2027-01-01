import {Component, DestroyRef, inject} from '@angular/core';
import {TestBed} from '@angular/core/testing';
import {By} from '@angular/platform-browser';
import {provideRouter, Router, RouterLink, RouterOutlet, RouteReuseStrategy} from '@angular/router';
import {RouterTestingHarness} from '@angular/router/testing';
import {provideNzIcons} from 'ng-zorro-antd/icon';
import {CloseOutline} from '@ant-design/icons-angular/icons';
import {RouteTabsComponent} from './route-tabs.component';
import {TabReuseStrategy} from './tab-reuse.strategy';

@Component({template: '<input aria-label="筛选条件">'})
class Page {
    readonly destroyRef = inject(DestroyRef);
}

@Component({
    imports: [RouterLink, RouterOutlet, RouteTabsComponent],
    template: `
        <a routerLink="/admin/a">打开 A</a>
        <app-route-tabs [menus]="menus" />
        <router-outlet />
    `
})
class Shell {
    readonly menus = [{
        path: 'admin/a', title: '菜单 A', level: 1, id: 1, name: 'a', order: 1,
        disabled: false, icon: '', selected: false, children: []
    }];
}

describe('路由标签页', () => {
    let harness: RouterTestingHarness;
    let router: Router;
    let allowNavigation: boolean;

    beforeAll(() => {

        // happy-dom 的观察器方法不可枚举，Zone.js 包装时会漏掉 disconnect。
        // 仅在这个测试环境恢复原始观察器，让 CDK 能正常释放菜单浮层。
        if (!MutationObserver.prototype.disconnect) {
            vi.stubGlobal('MutationObserver', Reflect.get(globalThis, '__zone_symbol__MutationObserver'));
        }
    });

    afterAll(() => vi.unstubAllGlobals());

    beforeEach(async () => {
        allowNavigation = true;
        TestBed.configureTestingModule({
            providers: [
                provideNzIcons([CloseOutline]),
                {provide: RouteReuseStrategy, useExisting: TabReuseStrategy},
                provideRouter([
                    {path: 'login', component: Page},
                    {
                        path: '', component: Shell, children: [{
                            path: 'admin',
                            loadChildren: () => ['a', 'b', 'c'].map(path => ({
                                path, component: Page, data: {tab: path.toUpperCase()},
                                canActivate: [() => allowNavigation]
                            }))
                        }]
                    }
                ])
            ]
        });
        router = TestBed.inject(Router);
        harness = await RouterTestingHarness.create('/admin/a');
    });

    function element<T extends HTMLElement = HTMLElement>(selector: string): T {
        return harness.routeNativeElement!.querySelector<T>(selector)!;
    }

    async function click(selector: string) {
        element(selector).click();
        await harness.fixture.whenStable();
        harness.detectChanges();
    }

    function currentPage(): Page {
        return harness.routeDebugElement!.query(By.directive(Page)).componentInstance;
    }

    async function openMenu(index: number) {
        const link = harness.routeNativeElement!.querySelectorAll('nav a')[index];
        const event = new MouseEvent('contextmenu', {bubbles: true, cancelable: true, button: 2});
        link.dispatchEvent(event);
        await harness.fixture.whenStable();
        harness.detectChanges();
        expect(event.defaultPrevented).toBe(true);

        // CDK 将菜单挂在文档的浮层容器中，菜单不在标签栏元素内部。
        const items = Array.from(document.querySelectorAll<HTMLButtonElement>('.tab-menu button'));
        expect(items.map(item => item.textContent?.trim())).toEqual(['关闭', '关闭其他标签页', '关闭右侧标签页']);
        return items;
    }

    async function choose(index: number, command: string) {
        const items = await openMenu(index);
        items.find(item => item.textContent?.trim() === command)!.click();
        await harness.fixture.whenStable();
        harness.detectChanges();
        expect(document.querySelector('.tab-menu')).toBeNull();
    }

    it('右键关闭后台标签时不切换页面，最后一个标签的两个批量操作均禁用', async () => {
        const first = currentPage();
        await harness.navigateByUrl('/admin/b');
        const second = currentPage();
        await choose(0, '关闭');
        expect(first.destroyRef.destroyed).toBe(true);
        expect(currentPage()).toBe(second);
        const [, others, right] = await openMenu(0);
        expect(others.getAttribute('aria-disabled')).toBe('true');
        expect(right.getAttribute('aria-disabled')).toBe('true');
    });

    it('对后台标签关闭其他标签页时，恢复该页并销毁其他页面', async () => {
        const first = currentPage();
        await harness.navigateByUrl('/admin/b');
        const second = currentPage();
        await harness.navigateByUrl('/admin/c');
        const third = currentPage();
        await choose(1, '关闭其他标签页');
        expect(currentPage()).toBe(second);
        expect(first.destroyRef.destroyed).toBe(true);
        expect(third.destroyRef.destroyed).toBe(true);
        expect(harness.routeNativeElement!.querySelectorAll('nav a')).toHaveLength(1);
    });

    it('按显示位置关闭右侧标签，在保留的标签中回到最近访问的页面', async () => {
        const first = currentPage();
        await harness.navigateByUrl('/admin/b');
        await harness.navigateByUrl('/admin/a');
        await harness.navigateByUrl('/admin/c');
        const third = currentPage();
        await choose(1, '关闭右侧标签页');
        expect(currentPage()).toBe(first);
        expect(third.destroyRef.destroyed).toBe(true);
        expect(harness.routeNativeElement!.querySelectorAll('nav a')).toHaveLength(2);
        const [, others, right] = await openMenu(1);
        expect(others.hasAttribute('aria-disabled')).toBe(false);
        expect(right.getAttribute('aria-disabled')).toBe('true');
    });

    it('关闭当前页右侧的所有后台标签，保留当前页面实例', async () => {
        const first = currentPage();
        await harness.navigateByUrl('/admin/b');
        const second = currentPage();
        await harness.navigateByUrl('/admin/c');
        const third = currentPage();
        await harness.navigateByUrl('/admin/a');
        await choose(0, '关闭右侧标签页');
        expect(currentPage()).toBe(first);
        expect(second.destroyRef.destroyed).toBe(true);
        expect(third.destroyRef.destroyed).toBe(true);
        expect(harness.routeNativeElement!.querySelectorAll('nav a')).toHaveLength(1);
    });

    it('批量关闭被守卫拦截时，保留全部标签与缓存', async () => {
        await harness.navigateByUrl('/admin/b');
        const second = currentPage();
        await harness.navigateByUrl('/admin/c');
        allowNavigation = false;
        await choose(0, '关闭右侧标签页');
        expect(router.url).toBe('/admin/c');
        expect(second.destroyRef.destroyed).toBe(false);
        expect(harness.routeNativeElement!.querySelectorAll('nav a')).toHaveLength(3);
    });

    it('从菜单和标签切换时复用页面，关闭当前页后回到最近访问的页面', async () => {
        const input = element<HTMLInputElement>('input');
        input.value = '未提交的条件';
        await harness.navigateByUrl('/admin/b');
        await harness.navigateByUrl('/admin/c?page=2#detail');
        await click('a[routerlink="/admin/a"]');
        expect(element('input')).toBe(input);
        expect(element<HTMLInputElement>('input').value).toBe('未提交的条件');
        expect(harness.routeNativeElement!.querySelectorAll('nav a')).toHaveLength(3);
        expect(element('[aria-current]').textContent?.trim()).toBe('菜单 A');
        await click('button[aria-label="关闭菜单 A"]');
        expect(router.url).toBe('/admin/c?page=2#detail');
        await click('nav a');
        expect(router.url).toBe('/admin/b');
        await harness.navigateByUrl('/admin/a');
        expect(element<HTMLInputElement>('input').value).toBe('');
    });

    it('按访问顺序而非创建顺序回退，关闭时销毁对应实例', async () => {
        const first = currentPage();
        await harness.navigateByUrl('/admin/b');
        await harness.navigateByUrl('/admin/c');
        const third = currentPage();
        await harness.navigateByUrl('/admin/a');
        await harness.navigateByUrl('/admin/b');
        const second = currentPage();
        expect(first.destroyRef.destroyed).toBe(false);
        await click('.active button');
        expect(router.url).toBe('/admin/a');
        expect(second.destroyRef.destroyed).toBe(true);
        await click('button[aria-label="关闭C"]');
        expect(third.destroyRef.destroyed).toBe(true);
        expect(first.destroyRef.destroyed).toBe(false);
    });

    it('关闭后台页不跳转，后续回退跳过该页，最后一页关闭后返回根路径', async () => {
        await harness.navigateByUrl('/admin/b');
        await harness.navigateByUrl('/admin/c');
        await click('button[aria-label="关闭B"]');
        expect(router.url).toBe('/admin/c');
        await click('.active button');
        expect(router.url).toBe('/admin/a');
        await click('.active button');
        expect(router.url).toBe('/');
        expect(element('nav')).toBeNull();
        expect(element('input')).toBeNull();
    });

    it('目标页面被守卫拒绝时不删除当前标签', async () => {
        await harness.navigateByUrl('/admin/b');
        allowNavigation = false;
        await click('.active button');
        expect(router.url).toBe('/admin/b');
        expect(harness.routeNativeElement!.querySelectorAll('nav a')).toHaveLength(2);
    });

    it('退出布局后清除所有缓存，再次登录不复用旧页面', async () => {
        const first = currentPage();
        await harness.navigateByUrl('/admin/b');
        const second = currentPage();
        await harness.navigateByUrl('/login');
        expect(first.destroyRef.destroyed).toBe(true);
        expect(second.destroyRef.destroyed).toBe(true);
        await harness.navigateByUrl('/admin/a');
        expect(currentPage()).not.toBe(first);
        expect(harness.routeNativeElement!.querySelectorAll('nav a')).toHaveLength(1);
        await harness.navigateByUrl('/admin/b');
        expect(currentPage()).not.toBe(second);
    });
});
