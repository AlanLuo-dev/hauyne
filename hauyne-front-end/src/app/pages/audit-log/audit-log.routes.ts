import {Routes} from '@angular/router';
import {AuditLogListComponent} from "./audit-log-list/audit-log-list.component";

/**
 * 审计日志路由
 */
export const AUDIT_LOG_ROUTES: Routes = [
    {path: 'audit-log', component: AuditLogListComponent},
];
