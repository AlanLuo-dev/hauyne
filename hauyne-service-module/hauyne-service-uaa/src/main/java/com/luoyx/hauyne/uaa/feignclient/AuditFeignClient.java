package com.luoyx.hauyne.uaa.feignclient;

import com.luoyx.hauyne.auditlog.api.AuditAPI;
import org.springframework.cloud.openfeign.FeignClient;

@FeignClient(value = "service-audit-log")
public interface AuditFeignClient extends AuditAPI {


}
