import {Injectable} from '@angular/core';
import {
    ActivatedRouteSnapshot, BaseRouteReuseStrategy, destroyDetachedRouteHandle, DetachedRouteHandle, Route
} from '@angular/router';

/**
 * Angular Router 在导航过程中自动调用下面的四个重写方法。
 * 以「用户管理 → 角色管理 → 用户管理」为例：
 *
 * 1. 离开用户管理时，shouldDetach 返回 true，Router 将页面从路由出口分离，
 *    再调用 store 保存它。此时组件仍然存活，筛选条件等成员变量也就保留了下来。
 * 2. 返回用户管理时，Router 通过 shouldAttach 和 retrieve 找到原页面，
 *    再调用 store(route, null) 移除缓存引用，将原页面挂回路由出口。
 * 3. 只有关闭标签或退出布局时，标签栏才会主动调用 close 或 clear 销毁缓存的页面。
 *
 * 如果只修改同一路由的查询参数，沿用父类 shouldReuseRoute 的默认行为，
 * Router 直接复用正在显示的组件，无需先分离再挂回。
 */
@Injectable({providedIn: 'root'})
export class TabReuseStrategy extends BaseRouteReuseStrategy {
    /**
     * 只存放已离开路由出口的后台页面。当前页面由 RouterOutlet 持有。
     * 键是路由配置对象，和标签栏判断是否为同一页的依据一致。
     * 值是 Angular 提供的句柄，包含恢复页面所需的组件实例和路由上下文。
     */
    private readonly handles = new Map<Route, DetachedRouteHandle>();

    /** 离开页面时，仅分离明确配置了 data.tab 的页面，登录页和布局本身按默认方式销毁。 */
    override shouldDetach(route: ActivatedRouteSnapshot): boolean {
        return !!route.routeConfig?.data?.['tab'];
    }

    /**
     * @param route  正在分离或重新挂载的路由快照
     * @param handle 分离时传入页面句柄，重新挂载时传入 null
     */
    override store(route: ActivatedRouteSnapshot, handle: DetachedRouteHandle | null): void {
        const key = route.routeConfig!;
        if (handle) {
            this.handles.set(key, handle);
        } else {

            // 页面即将重新显示。这里若调用 close，就会销毁 Router 正准备挂回的组件。
            this.handles.delete(key);
        }
    }

    /** 进入目标路由时，有缓存就恢复原页面。首次打开或关闭后重开时，由 Router 创建新组件。 */
    override shouldAttach(route: ActivatedRouteSnapshot): boolean {
        return this.retrieve(route) !== null;
    }

    /** 同一次导航中 Router 可能多次读取句柄，因此这里只读取，等 store 收到 null 再移除。 */
    override retrieve(route: ActivatedRouteSnapshot): DetachedRouteHandle | null {
        return route.routeConfig ? this.handles.get(route.routeConfig) ?? null : null;
    }

    /**
     * 彻底关闭一个已分离的页面。仅从 Map 删除记录不会触发组件的 ngOnDestroy，
     * 还需让 Angular 销毁句柄，页面才能执行断开 ResizeObserver 等清理逻辑。
     */
    close(key: Route): void {
        const handle = this.handles.get(key);
        if (handle) {
            this.handles.delete(key);
            destroyDetachedRouteHandle(handle);
        }
    }

    /** 策略是应用级单例，退出布局时要主动清空缓存，避免下一个用户恢复上一个用户的页面。 */
    clear(): void {
        for (const key of this.handles.keys()) {
            this.close(key);
        }
    }
}
