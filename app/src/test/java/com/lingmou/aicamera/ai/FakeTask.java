package com.lingmou.aicamera.ai;

import com.google.android.gms.tasks.OnCanceledListener;
import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Task;
import android.app.Activity;
import java.util.concurrent.Executor;
import java.util.ArrayList;
import java.util.List;

/** Controllable Task test double; can be completed, failed, canceled, or notified twice. */
public final class FakeTask<T> extends Task<T> {
    private enum State { PENDING, SUCCESS, FAILED, CANCELED }

    private State state = State.PENDING;
    private Exception exception;
    private T result;
    private final List<OnSuccessListener<? super T>> successListeners = new ArrayList<>();
    private final List<OnFailureListener> failureListeners = new ArrayList<>();
    private final List<OnCanceledListener> canceledListeners = new ArrayList<>();
    private boolean duplicateNotifications;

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

    private void notifySuccess() {
        for (OnSuccessListener<? super T> listener : successListeners) {
            listener.onSuccess(result);
        }
    }

    private void notifyFailure() {
        for (OnFailureListener listener : failureListeners) {
            listener.onFailure(exception);
        }
    }

    private void notifyCanceled() {
        for (OnCanceledListener listener : canceledListeners) {
            listener.onCanceled();
        }
    }

    @Override
    public Task<T> addOnSuccessListener(Executor executor, OnSuccessListener<? super T> listener) {
        successListeners.add(listener);
        if (state == State.SUCCESS) listener.onSuccess(result);
        return this;
    }

    @Override
    public Task<T> addOnSuccessListener(Activity activity, OnSuccessListener<? super T> listener) {
        return addOnSuccessListener(listener);
    }

    @Override
    public Task<T> addOnFailureListener(Executor executor, OnFailureListener listener) {
        failureListeners.add(listener);
        if (state == State.FAILED) listener.onFailure(exception);
        return this;
    }

    @Override
    public Task<T> addOnFailureListener(Activity activity, OnFailureListener listener) {
        return addOnFailureListener(listener);
    }

    @Override
    public Task<T> addOnCanceledListener(Executor executor, OnCanceledListener listener) {
        canceledListeners.add(listener);
        if (state == State.CANCELED) listener.onCanceled();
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
        successListeners.add(listener);
        if (state == State.SUCCESS) listener.onSuccess(result);
        return this;
    }

    @Override
    public Task<T> addOnFailureListener(OnFailureListener listener) {
        failureListeners.add(listener);
        if (state == State.FAILED) listener.onFailure(exception);
        return this;
    }

    @Override
    public Task<T> addOnCanceledListener(OnCanceledListener listener) {
        canceledListeners.add(listener);
        if (state == State.CANCELED) listener.onCanceled();
        return this;
    }
}
