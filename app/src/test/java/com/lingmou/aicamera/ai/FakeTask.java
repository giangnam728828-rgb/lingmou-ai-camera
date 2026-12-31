package com.lingmou.aicamera.ai;

import com.google.android.gms.tasks.OnCanceledListener;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Task;
import android.app.Activity;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/**
 * Controllable Task test double; can be completed, failed, canceled, or notified twice.
 * Listeners are dispatched through the Executor passed to the addOn*Listener overload (or the
 * direct executor for the implicit overload), mirroring the real GMS Task execution contract.
 */
public final class FakeTask<T> extends Task<T> {
    private enum State { PENDING, SUCCESS, FAILED, CANCELED }

    private static final Executor DIRECT_EXECUTOR = Runnable::run;

    private static final class SuccessEntry<T> {
        final Executor executor;
        final OnSuccessListener<? super T> listener;

        SuccessEntry(Executor executor, OnSuccessListener<? super T> listener) {
            this.executor = executor;
            this.listener = listener;
        }
    }

    private static final class FailureEntry {
        final Executor executor;
        final OnFailureListener listener;

        FailureEntry(Executor executor, OnFailureListener listener) {
            this.executor = executor;
            this.listener = listener;
        }
    }

    private static final class CanceledEntry {
        final Executor executor;
        final OnCanceledListener listener;

        CanceledEntry(Executor executor, OnCanceledListener listener) {
            this.executor = executor;
            this.listener = listener;
        }
    }

    private State state = State.PENDING;
    private Exception exception;
    private T result;
    private final List<SuccessEntry<T>> successListeners = new ArrayList<>();
    private final List<FailureEntry> failureListeners = new ArrayList<>();
    private final List<CanceledEntry> canceledListeners = new ArrayList<>();
    private boolean duplicateNotifications;
    private Executor lastSuccessExecutor;
    private Executor lastFailureExecutor;
    private Executor lastCanceledExecutor;
    private int listenerRegistrationsWithoutExecutor;

    public FakeTask(T initialValue) {
        this.result = initialValue;
    }

    public void complete(T value) {
        state = State.SUCCESS;
        result = value;
        notifySuccess();
        if (duplicateNotifications) notifySuccess();
    }

    public void fail(Exception error) {
        state = State.FAILED;
        exception = error;
        notifyFailure();
        if (duplicateNotifications) notifyFailure();
    }

    public void cancelTask() {
        state = State.CANCELED;
        notifyCanceled();
        if (duplicateNotifications) notifyCanceled();
    }

    public void setDuplicateNotifications(boolean value) {
        duplicateNotifications = value;
    }

    public Executor getLastSuccessExecutor() {
        return lastSuccessExecutor;
    }

    public Executor getLastFailureExecutor() {
        return lastFailureExecutor;
    }

    public Executor getLastCanceledExecutor() {
        return lastCanceledExecutor;
    }

    public int getListenerRegistrationsWithoutExecutor() {
        return listenerRegistrationsWithoutExecutor;
    }

    private void notifySuccess() {
        for (SuccessEntry<T> entry : new ArrayList<>(successListeners)) {
            entry.executor.execute(() -> entry.listener.onSuccess(result));
        }
    }

    private void notifyFailure() {
        for (FailureEntry entry : new ArrayList<>(failureListeners)) {
            entry.executor.execute(() -> entry.listener.onFailure(exception));
        }
    }

    private void notifyCanceled() {
        for (CanceledEntry entry : new ArrayList<>(canceledListeners)) {
            entry.executor.execute(entry.listener::onCanceled);
        }
    }

    @Override
    public Task<T> addOnSuccessListener(Executor executor, OnSuccessListener<? super T> listener) {
        lastSuccessExecutor = executor;
        successListeners.add(new SuccessEntry<>(executor, listener));
        if (state == State.SUCCESS) {
            executor.execute(() -> listener.onSuccess(result));
        }
        return this;
    }

    @Override
    public Task<T> addOnSuccessListener(Activity activity, OnSuccessListener<? super T> listener) {
        return addOnSuccessListener(listener);
    }

    @Override
    public Task<T> addOnFailureListener(Executor executor, OnFailureListener listener) {
        lastFailureExecutor = executor;
        failureListeners.add(new FailureEntry(executor, listener));
        if (state == State.FAILED) {
            executor.execute(() -> listener.onFailure(exception));
        }
        return this;
    }

    @Override
    public Task<T> addOnFailureListener(Activity activity, OnFailureListener listener) {
        return addOnFailureListener(listener);
    }

    @Override
    public Task<T> addOnCanceledListener(Executor executor, OnCanceledListener listener) {
        lastCanceledExecutor = executor;
        canceledListeners.add(new CanceledEntry(executor, listener));
        if (state == State.CANCELED) {
            executor.execute(listener::onCanceled);
        }
        return this;
    }

    @Override
    public Task<T> addOnCanceledListener(Activity activity, OnCanceledListener listener) {
        return addOnCanceledListener(listener);
    }

    @Override
    public boolean isComplete() {
        return state != State.PENDING;
    }

    @Override
    public boolean isSuccessful() {
        return state == State.SUCCESS;
    }

    @Override
    public boolean isCanceled() {
        return state == State.CANCELED;
    }

    @Override
    public T getResult() {
        return result;
    }

    @Override
    public <X extends Throwable> T getResult(Class<X> exceptionType) throws X {
        return result;
    }

    @Override
    public Exception getException() {
        return exception;
    }

    @Override
    public Task<T> addOnSuccessListener(OnSuccessListener<? super T> listener) {
        listenerRegistrationsWithoutExecutor++;
        successListeners.add(new SuccessEntry<>(DIRECT_EXECUTOR, listener));
        if (state == State.SUCCESS) {
            listener.onSuccess(result);
        }
        return this;
    }

    @Override
    public Task<T> addOnFailureListener(OnFailureListener listener) {
        listenerRegistrationsWithoutExecutor++;
        failureListeners.add(new FailureEntry(DIRECT_EXECUTOR, listener));
        if (state == State.FAILED) {
            listener.onFailure(exception);
        }
        return this;
    }

    @Override
    public Task<T> addOnCanceledListener(OnCanceledListener listener) {
        listenerRegistrationsWithoutExecutor++;
        canceledListeners.add(new CanceledEntry(DIRECT_EXECUTOR, listener));
        if (state == State.CANCELED) {
            listener.onCanceled();
        }
        return this;
    }
}
