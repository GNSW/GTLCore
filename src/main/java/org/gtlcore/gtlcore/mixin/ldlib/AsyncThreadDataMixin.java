package org.gtlcore.gtlcore.mixin.ldlib;

import com.lowdragmc.lowdraglib.async.AsyncThreadData;
import com.lowdragmc.lowdraglib.async.IAsyncLogic;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.concurrent.CopyOnWriteArrayList;

@Mixin(AsyncThreadData.class)
public abstract class AsyncThreadDataMixin {

    // A chunk can register thousands of listeners between two ticks. Append the
    // whole run at the next read/removal, preserving duplicate and iteration order.
    @Unique
    private final ArrayList<IAsyncLogic> gtlcore$pending = new ArrayList<>();

    @WrapOperation(method = "addAsyncLogic",
                   remap = false,
                   at = @At(value = "INVOKE",
                            target = "Ljava/util/concurrent/CopyOnWriteArrayList;add(Ljava/lang/Object;)Z"))
    private boolean gtlcore$enqueue(CopyOnWriteArrayList<IAsyncLogic> listeners, Object entry, Operation<Boolean> add) {
        synchronized (listeners) {
            return gtlcore$pending.add((IAsyncLogic) entry);
        }
    }

    @Unique
    private void gtlcore$flush(CopyOnWriteArrayList<IAsyncLogic> listeners) {
        if (!gtlcore$pending.isEmpty()) {
            listeners.addAll(gtlcore$pending);
            gtlcore$pending.clear();
        }
    }

    @WrapOperation(method = "searchingTask",
                   remap = false,
                   at = @At(value = "INVOKE",
                            target = "Ljava/util/concurrent/CopyOnWriteArrayList;iterator()Ljava/util/Iterator;"))
    private Iterator<IAsyncLogic> gtlcore$snapshot(CopyOnWriteArrayList<IAsyncLogic> listeners,
                                                   Operation<Iterator<IAsyncLogic>> iterator) {
        synchronized (listeners) {
            gtlcore$flush(listeners);
            return iterator.call(listeners);
        }
    }

    @WrapOperation(method = "removeAsyncLogic",
                   remap = false,
                   at = @At(value = "INVOKE",
                            target = "Ljava/util/concurrent/CopyOnWriteArrayList;remove(Ljava/lang/Object;)Z"))
    private boolean gtlcore$remove(CopyOnWriteArrayList<IAsyncLogic> listeners, Object entry, Operation<Boolean> remove) {
        synchronized (listeners) {
            gtlcore$flush(listeners);
            return remove.call(listeners, entry);
        }
    }

    @WrapOperation(method = "removeAsyncLogic",
                   remap = false,
                   at = @At(value = "INVOKE",
                            target = "Ljava/util/concurrent/CopyOnWriteArrayList;isEmpty()Z"))
    private boolean gtlcore$isEmpty(CopyOnWriteArrayList<IAsyncLogic> listeners, Operation<Boolean> empty) {
        synchronized (listeners) {
            return gtlcore$pending.isEmpty() && empty.call(listeners);
        }
    }

    @ModifyArg(method = "createExecutorService",
               at = @At(value = "INVOKE",
                        target = "Ljava/util/concurrent/ScheduledExecutorService;scheduleAtFixedRate(Ljava/lang/Runnable;JJLjava/util/concurrent/TimeUnit;)Ljava/util/concurrent/ScheduledFuture;"),
               index = 2,
               remap = false)
    private long modifyDelay(long delay) {
        return 500L;
    }
}
