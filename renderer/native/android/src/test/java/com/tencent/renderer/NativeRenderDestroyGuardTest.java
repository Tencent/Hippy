/* Tencent is pleased to support the open source community by making Hippy available.
 * Copyright (C) 2018 THL A29 Limited, a Tencent company. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.tencent.renderer;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.tencent.mtt.hippy.serialization.string.InternalizedStringTable;
import com.tencent.mtt.hippy.uimanager.RenderManager;
import com.tencent.mtt.hippy.utils.UIThreadUtils;
import com.tencent.renderer.node.VirtualNodeManager;
import com.tencent.renderer.utils.EventUtils.EventType;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.powermock.api.mockito.PowerMockito;
import org.powermock.core.classloader.annotations.PowerMockIgnore;
import org.powermock.core.classloader.annotations.PrepareForTest;
import org.powermock.core.classloader.annotations.SuppressStaticInitializationFor;
import org.powermock.modules.junit4.PowerMockRunner;
import org.powermock.reflect.Whitebox;

@RunWith(PowerMockRunner.class)
@PrepareForTest({UIThreadUtils.class, NativeRendererManager.class, InternalizedStringTable.class})
@SuppressStaticInitializationFor("com.tencent.mtt.hippy.utils.UIThreadUtils")
@PowerMockIgnore({
        "org.mockito.*",
        "org.robolectric.*",
        "androidx.*",
        "android.*",
})
public class NativeRenderDestroyGuardTest {

    private final List<Runnable> mPostedRunnables = new ArrayList<>();

    @Before
    public void setUp() throws Exception {
        mPostedRunnables.clear();
        PowerMockito.mockStatic(UIThreadUtils.class);
        PowerMockito.doAnswer(invocation -> {
            mPostedRunnables.add((Runnable) invocation.getArguments()[0]);
            return null;
        }).when(UIThreadUtils.class, "runOnUiThread", any(Runnable.class));
        PowerMockito.doAnswer(invocation -> false).when(UIThreadUtils.class, "isOnUiThread");
        PowerMockito.mockStatic(NativeRendererManager.class);
        PowerMockito.suppress(PowerMockito.method(InternalizedStringTable.class, "release"));
    }

    @Test
    public void renderProviderIgnoresCallbacksAfterDestroy() throws Exception {
        NativeRenderDelegate delegate = mock(NativeRenderDelegate.class);
        NativeRenderProvider provider = new NativeRenderProvider(delegate);
        provider.destroy();

        provider.createNode(1, new byte[0]);
        provider.updateNode(1, new byte[0]);
        provider.deleteNode(1, new int[]{1});
        provider.moveNode(1, new int[]{1}, 2, 0, 0);
        provider.moveNode(1, new byte[0]);
        provider.updateLayout(1, new byte[0]);
        provider.updateEventListener(1, new byte[0]);
        assertEquals(0L, provider.measure(1, 2, 10f, 0, 10f, 0));
        provider.callUIFunction(1, 2, 3L, "fn", new byte[0]);
        provider.endBatch(1);
        provider.doPromiseCallBack(0, 1L, "fn", 1, 2, null);
        provider.dispatchEvent(1, 2, "onClick", null, false, false);

        verify(delegate, never()).endBatch(anyInt());
        verify(delegate, never()).deleteNode(anyInt(), any());
        verify(delegate, never()).measure(anyInt(), anyInt(), any(Float.TYPE), anyInt(),
                any(Float.TYPE), anyInt());
        assertEquals(0, mPostedRunnables.size());
    }

    @Test
    public void rendererSkipsEmptyQueuePostAndIgnoresBatchAfterDestroy() throws Exception {
        PowerMockito.suppress(PowerMockito.constructor(NativeRenderer.class));
        NativeRenderer renderer = Whitebox.newInstance(NativeRenderer.class);
        RenderManager mockRenderManager = mock(RenderManager.class);
        VirtualNodeManager mockVirtualNodeManager = mock(VirtualNodeManager.class);
        NativeRenderProvider mockRenderProvider = mock(NativeRenderProvider.class);

        // Simulate queue already drained before executeUITask() inspects size()
        BlockingQueue<Object> emptyQueue = new LinkedBlockingQueue<Object>(100) {
            @Override
            public int size() {
                return 0;
            }
        };
        Whitebox.setInternalState(renderer, "mRenderManager", mockRenderManager);
        Whitebox.setInternalState(renderer, "mVirtualNodeManager", mockVirtualNodeManager);
        Whitebox.setInternalState(renderer, "mRenderProvider", mockRenderProvider);
        Whitebox.setInternalState(renderer, "mUITaskQueue", emptyQueue);
        Whitebox.setInternalState(renderer, "mFcpBatchState",
                NativeRenderer.FCPBatchState.WATCHING);

        renderer.endBatch(1);
        assertEquals(0, mPostedRunnables.size());

        // Normal non-empty queue enqueues a runnable onto UIThreadUtils
        BlockingQueue<Object> uiTaskQueue = new LinkedBlockingQueue<>(100);
        Whitebox.setInternalState(renderer, "mUITaskQueue", uiTaskQueue);
        renderer.endBatch(1);
        assertEquals(1, mPostedRunnables.size());

        // Destroy occurs before posted runnable executes on UI thread
        renderer.destroy();
        verify(mockRenderProvider).destroy();
        verify(mockRenderManager).destroy();

        // Queued runnable must no-op once mDestroyed is true
        mPostedRunnables.get(0).run();
        verify(mockRenderManager, never()).batch(anyInt());

        // Subsequent endBatch / dispatchEvent after destroy must not post to UIThreadUtils
        mPostedRunnables.clear();
        renderer.endBatch(1);
        renderer.dispatchEvent(1, 2, "onLayout", null, false, false,
                EventType.EVENT_TYPE_COMPONENT);
        assertEquals(0, mPostedRunnables.size());
        verify(mockRenderProvider, never()).dispatchEvent(anyInt(), anyInt(), any(), any(),
                anyBoolean(), anyBoolean());
    }
}
