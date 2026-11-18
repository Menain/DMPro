package com.clougence.clouddm.sdk.execute.session.rdb;

import static org.junit.Assert.*;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;

import org.junit.Test;

import com.clougence.clouddm.base.metadata.ds.DataSourceConfig;
import com.clougence.clouddm.sdk.execute.session.SessionHook;
import com.clougence.clouddm.sdk.model.exception.ThirdPartyApiException;
import com.clougence.drivers.DsObject;

public class DefaultRdbSessionTransactionTest {
    @Test
    public void commitFailurePropagatesOriginalSqlState() {
        SQLException failure = new SQLException("commit outcome lost", "08006");
        DefaultRdbSession session = session("commit", failure);
        try {
            session.commit();
            fail("commit must not swallow the driver failure");
        } catch (ThirdPartyApiException expected) {
            assertSame(failure, expected.getCause());
            assertEquals("08006", ((SQLException) expected.getCause()).getSQLState());
        }
    }

    @Test
    public void rollbackFailurePropagatesOriginalSqlState() {
        SQLException failure = new SQLException("rollback outcome lost", "08006");
        DefaultRdbSession session = session("rollback", failure);
        try {
            session.rollback();
            fail("rollback must not claim success after a driver failure");
        } catch (ThirdPartyApiException expected) {
            assertSame(failure, expected.getCause());
        }
    }

    @Test
    public void confirmedCommitAndRollbackReturnNormally() {
        DefaultRdbSession session = session(null, null);
        session.commit();
        session.rollback();
    }

    private DefaultRdbSession session(String failureMethod, SQLException failure) {
        SessionHook hook = (SessionHook) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { SessionHook.class },
            (instance, method, arguments) -> {
                if (method.getName().equals(failureMethod)) {
                    throw failure;
                }
                return null;
            });
        Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { Connection.class },
            (instance, method, arguments) -> null);
        return new DefaultRdbSession("test", new DataSourceConfig(), new DsObject<>(new Properties(), connection, null), hook);
    }
}
