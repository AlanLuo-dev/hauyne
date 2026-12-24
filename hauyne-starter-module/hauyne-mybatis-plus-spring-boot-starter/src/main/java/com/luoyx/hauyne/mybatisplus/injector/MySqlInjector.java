package com.luoyx.hauyne.mybatisplus.injector;

import com.baomidou.mybatisplus.core.injector.AbstractMethod;
import com.baomidou.mybatisplus.core.injector.DefaultSqlInjector;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.LogicDeleteProperties;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.method.ArchiveMethod;
import com.luoyx.hauyne.mybatisplus.mapper.GenericMapper;
import org.apache.ibatis.session.Configuration;

import java.util.List;

/** 保留 MyBatis-Plus 的默认 CRUD，只为有主键的 Hauyne Mapper 增加归档操作。 */
public class MySqlInjector extends DefaultSqlInjector {

    private final LogicDeleteProperties properties;

    public MySqlInjector(LogicDeleteProperties properties) {
        properties.validate();
        this.properties = properties;
    }

    @Override
    public List<AbstractMethod> getMethodList(Configuration configuration, Class<?> mapperClass, TableInfo tableInfo) {
        List<AbstractMethod> methods = super.getMethodList(configuration, mapperClass, tableInfo);
        if (GenericMapper.class.isAssignableFrom(mapperClass) && tableInfo.havePK() && !tableInfo.isWithLogicDelete()) {
            methods.addAll(ArchiveMethod.forTable(tableInfo, properties));
        }
        return methods;
    }
}
