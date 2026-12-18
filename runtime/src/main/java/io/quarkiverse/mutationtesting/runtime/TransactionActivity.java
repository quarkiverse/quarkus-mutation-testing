package io.quarkiverse.mutationtesting.runtime;

import java.lang.reflect.Method;
import java.util.Map;

import jakarta.transaction.Status;
import jakarta.transaction.SystemException;
import jakarta.transaction.Transaction;
import jakarta.transaction.Transactional;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ArcContainer;

/**
 * Checks whether an invocation under {@code @Transactional} performed transactional work during the
 * reference run, so surviving read-only transaction mutants can be marked as likely equivalent.
 */
final class TransactionActivity {

    private static final String TRANSACTION_IMPLE_CLASS = "com.arjuna.ats.internal.jta.transaction.arjunacore.TransactionImple";
    private static final String HIBERNATE_SESSION_CLASS = "org.hibernate.Session";

    private static final Class<?> TRANSACTION_IMPLE = loadClass(TRANSACTION_IMPLE_CLASS);
    private static final Method GET_RESOURCES = loadMethod(TRANSACTION_IMPLE, "getResources");
    private static final Class<?> HIBERNATE_SESSION = loadClass(HIBERNATE_SESSION_CLASS);
    private static final Method IS_DIRTY = loadMethod(HIBERNATE_SESSION, "isDirty");

    private TransactionActivity() {
    }

    static int enlistedResourceCount(Transaction transaction) {
        if (transaction == null || GET_RESOURCES == null || !TRANSACTION_IMPLE.isInstance(transaction)) {
            return 0;
        }
        try {
            Map<?, ?> resources = (Map<?, ?>) GET_RESOURCES.invoke(transaction);
            return resources == null ? 0 : resources.size();
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    static boolean didWork(Transaction transaction, int resourcesBefore, boolean threw, Transactional.TxType txType) {
        if (threw || txType == Transactional.TxType.MANDATORY || txType == Transactional.TxType.NEVER) {
            return true;
        }
        if (transaction == null) {
            return false;
        }
        try {
            int status = transaction.getStatus();
            if (status == Status.STATUS_MARKED_ROLLBACK
                    || status == Status.STATUS_ROLLING_BACK
                    || status == Status.STATUS_ROLLEDBACK) {
                return true;
            }
        } catch (SystemException e) {
            return true;
        }
        Boolean dirty = hibernateSessionDirty();
        if (dirty != null) {
            return dirty;
        }
        return enlistedResourceCount(transaction) > resourcesBefore;
    }

    private static Boolean hibernateSessionDirty() {
        if (HIBERNATE_SESSION == null || IS_DIRTY == null) {
            return null;
        }
        ArcContainer container = Arc.container();
        if (container == null) {
            return null;
        }
        try {
            Object session = container.instance(HIBERNATE_SESSION).get();
            if (session == null) {
                return null;
            }
            return (Boolean) IS_DIRTY.invoke(session);
        } catch (RuntimeException | ReflectiveOperationException e) {
            return null;
        }
    }

    private static Class<?> loadClass(String name) {
        try {
            return Class.forName(name, false, TransactionActivity.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            return null;
        }
    }

    private static Method loadMethod(Class<?> owner, String name) {
        if (owner == null) {
            return null;
        }
        try {
            return owner.getMethod(name);
        } catch (NoSuchMethodException e) {
            return null;
        }
    }
}
