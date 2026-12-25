package com.luoyx.hauyne.mybatisplus.injector;

import com.baomidou.mybatisplus.core.injector.AbstractMethod;
import com.baomidou.mybatisplus.core.injector.DefaultSqlInjector;
import com.baomidou.mybatisplus.core.metadata.TableInfo;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.LogicDeleteProperties;
import com.luoyx.hauyne.mybatisplus.injector.logicdelete.method.ArchiveMethod;
import com.luoyx.hauyne.mybatisplus.mapper.GenericMapper;
import org.apache.ibatis.session.Configuration;

import java.util.List;

/**
 * 保留 MyBatis-Plus 的默认 CRUD 方法，为继承 {@link GenericMapper}、具有主键且未启用原生逻辑删除的实体注册归档操作。
 */
public class MySqlInjector extends DefaultSqlInjector {

    private final LogicDeleteProperties properties;

    /**
     * 校验归档命名配置，避免将非法标识符拼入 SQL。
     *
     * @param properties 归档表前缀和审计列名配置
     * @throws IllegalArgumentException 配置中的标识符非法或两个审计列同名
     */
    public MySqlInjector(LogicDeleteProperties properties) {
        properties.validate();
        this.properties = properties;
    }

    /**
     * 为当前 Mapper 收集默认 CRUD 方法和适用的归档方法。
     *
     * @param configuration 当前数据源的 MyBatis 配置
     * @param mapperClass   待注入方法的 Mapper 接口
     * @param tableInfo     对应实体的表名、主键、字段和原生逻辑删除配置
     * @return 需要向该 Mapper 注册的全部方法
     */
    @Override
    public List<AbstractMethod> getMethodList(Configuration configuration, Class<?> mapperClass, TableInfo tableInfo) {
        List<AbstractMethod> methods = super.getMethodList(configuration, mapperClass, tableInfo);
        if (GenericMapper.class.isAssignableFrom(mapperClass) && tableInfo.havePK() && !tableInfo.isWithLogicDelete()) {
            methods.addAll(ArchiveMethod.forTable(tableInfo, properties));
        }
        return methods;
    }
}
