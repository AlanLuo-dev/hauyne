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
