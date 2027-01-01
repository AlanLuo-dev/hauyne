import {Routes} from '@angular/router';
import {RoleListComponent} from "./role/role-list/role-list.component";
import {DictTypeListComponent} from "./dictionary/dict-type/dict-type-list/dict-type-list.component";
import {LoginHistoryComponent} from "./login-history/login-history.component";
import {AuthorityListComponent} from "./authority/authority-list/authority-list.component";
import {UserListComponent} from "./user/user-list/user-list.component";

export const ADMIN_ROUTES: Routes = [
    {path: 'role', component: RoleListComponent, data: {tab: '角色管理'}},
    {path: 'dictionary/dict-type', component: DictTypeListComponent, data: {tab: '字典管理'}},
    {path: 'login-history', component: LoginHistoryComponent, data: {tab: '登录历史'}},
    {path: 'authority', component: AuthorityListComponent, data: {tab: '权限管理'}},
    {path: 'user', component: UserListComponent, data: {tab: '用户管理'}}
];
