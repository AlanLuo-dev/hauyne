import {Injectable} from '@angular/core';
import {
    ActivatedRouteSnapshot, BaseRouteReuseStrategy, destroyDetachedRouteHandle, DetachedRouteHandle, Route
} from '@angular/router';

/** 每个带有 data.tab 的菜单路由保留一个页面实例，查询参数变化时仍使用同一页。 */
@Injectable({providedIn: 'root'})
export class TabReuseStrategy extends BaseRouteReuseStrategy {
    private readonly handles = new Map<Route, DetachedRouteHandle>();

    override shouldDetach(route: ActivatedRouteSnapshot): boolean {
        return !!route.routeConfig?.data?.['tab'];
    }

    override store(route: ActivatedRouteSnapshot, handle: DetachedRouteHandle | null): void {
        const key = route.routeConfig!;
        if (handle) {
            this.handles.set(key, handle);
        } else {

            // Angular 正在重新挂载该实例，只移除缓存引用。
            this.handles.delete(key);
        }
    }

    override shouldAttach(route: ActivatedRouteSnapshot): boolean {
        return this.retrieve(route) !== null;
    }

    override retrieve(route: ActivatedRouteSnapshot): DetachedRouteHandle | null {
        return route.routeConfig ? this.handles.get(route.routeConfig) ?? null : null;
    }

    close(key: Route): void {
        const handle = this.handles.get(key);
        if (handle) {
            this.handles.delete(key);
            destroyDetachedRouteHandle(handle);
        }
    }

    clear(): void {
        for (const key of this.handles.keys()) {
            this.close(key);
        }
    }
}
