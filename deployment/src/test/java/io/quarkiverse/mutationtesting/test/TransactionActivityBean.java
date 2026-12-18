package io.quarkiverse.mutationtesting.test;

import javax.transaction.xa.XAResource;
import javax.transaction.xa.Xid;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.RollbackException;
import jakarta.transaction.SystemException;
import jakarta.transaction.TransactionManager;
import jakarta.transaction.Transactional;

@ApplicationScoped
class TransactionActivityBean {

    @Inject
    TransactionManager transactionManager;

    @Transactional
    public String readOnly() {
        return "ok";
    }

    @Transactional
    public void enlistResource() throws SystemException, RollbackException {
        transactionManager.getTransaction().enlistResource(new DummyXaResource());
    }

    @Transactional
    public void markRollback() throws SystemException {
        transactionManager.setRollbackOnly();
    }

    @Transactional
    public void failWithException() {
        throw new IllegalStateException("boom");
    }

    private static final class DummyXaResource implements XAResource {

        @Override
        public void commit(Xid xid, boolean onePhase) {
        }

        @Override
        public void end(Xid xid, int flags) {
        }

        @Override
        public void forget(Xid xid) {
        }

        @Override
        public int getTransactionTimeout() {
            return 0;
        }

        @Override
        public boolean isSameRM(XAResource xares) {
            return this == xares;
        }

        @Override
        public int prepare(Xid xid) {
            return XA_OK;
        }

        @Override
        public Xid[] recover(int flag) {
            return new Xid[0];
        }

        @Override
        public void rollback(Xid xid) {
        }

        @Override
        public boolean setTransactionTimeout(int seconds) {
            return false;
        }

        @Override
        public void start(Xid xid, int flags) {
        }
    }
}
