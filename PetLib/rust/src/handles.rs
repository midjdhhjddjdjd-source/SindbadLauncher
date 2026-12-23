//! 句柄表：JNI 边界不再把裸指针交给 Java。
//!
//! 句柄是一个打包进 `u64` 的编号，高 8 位是类型标签，低 56 位是只增不复用的计数器。
//! 计数不回收，所以"已经释放的句柄"永远不可能重新指向另一个对象；类型标签让场景句柄
//! 不能冒充模型句柄。0 永远非法，调用侧现有的 `ptr != 0` 判断保持成立。
//!
//! 取值返回 [`HandleGuard`]，它在整个使用期间持有表锁：句柄还活着的时候对象不会被
//! 释放，释放与使用不可能交错。锁只在单次 JNI 调用期间持有，渲染线程本来就是句柄的
//! 唯一使用者，因此正确调用方的行为不变。

use std::collections::HashMap;
use std::ops::{Deref, DerefMut};
use std::sync::{Mutex, MutexGuard, PoisonError};

/// 独立预览用的 `PetModel`（`nativeCreate` / `nativeDestroy` 系列）
pub(crate) const KIND_PET_MODEL: u64 = 1;
/// 场景 `Scene`（`nativeSceneCreate` / `nativeSceneDestroy` 系列）
pub(crate) const KIND_SCENE: u64 = 2;
/// 尚未加入场景的 `Model`（`nativeModelCreate*` 产出，`nativeSceneAddModel` 消费）
pub(crate) const KIND_MODEL: u64 = 3;

const KIND_SHIFT: u32 = 56;
const COUNTER_MASK: u64 = (1 << KIND_SHIFT) - 1;

/// 句柄是否属于 `kind` 这一类（0 永远不属于任何一类）。
pub(crate) fn is_kind(handle: u64, kind: u64) -> bool {
    handle != 0 && (handle >> KIND_SHIFT) == kind
}

/// 一类对象的存活表。
pub(crate) struct HandleTable<T> {
    inner: Mutex<Inner<T>>,
}

struct Inner<T> {
    live: HashMap<u64, Box<T>>,
    next: u64,
}

impl<T> HandleTable<T> {
    pub(crate) fn new() -> Self {
        Self {
            inner: Mutex::new(Inner {
                live: HashMap::new(),
                next: 1,
            }),
        }
    }

    /// 取表锁。调用方 panic 造成的毒化不应该让整张表报废：
    /// JNI 边界已经用 `catch_unwind` 兜底，表本身只是一个编号到对象的映射。
    fn lock(&self) -> MutexGuard<'_, Inner<T>> {
        self.inner.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// 登记一个对象并返回它的句柄。编号只增不减，冲突（计数器回绕）时跳过。
    pub(crate) fn insert(&self, kind: u64, value: T) -> u64 {
        let mut inner = self.lock();
        let handle = loop {
            let counter = inner.next & COUNTER_MASK;
            inner.next = inner.next.wrapping_add(1);
            if counter == 0 {
                continue;
            }
            let handle = (kind << KIND_SHIFT) | counter;
            if !inner.live.contains_key(&handle) {
                break handle;
            }
        };
        inner.live.insert(handle, Box::new(value));
        handle
    }

    /// 校验句柄并借出对象；句柄未知、类型不符或已释放时返回 `None`。
    pub(crate) fn get(&self, handle: u64, kind: u64) -> Option<HandleGuard<'_, T>> {
        if !is_kind(handle, kind) {
            return None;
        }
        let mut inner = self.lock();
        let ptr = {
            let entry = inner.live.get_mut(&handle)?;
            &mut **entry as *mut T
        };
        Some(HandleGuard {
            _inner: inner,
            ptr,
        })
    }

    /// 校验句柄并取出对象所有权；未知、类型不符或已释放时返回 `None`。
    /// 只有真正取走的那一次会成功，重复释放拿到的是 `None` 而不是二次 free。
    pub(crate) fn take(&self, handle: u64, kind: u64) -> Option<T> {
        if !is_kind(handle, kind) {
            return None;
        }
        let mut inner = self.lock();
        inner.live.remove(&handle).map(|boxed| *boxed)
    }

    /// 句柄当前是否存活（供测试与诊断使用）。
    #[cfg(test)]
    fn is_live(&self, handle: u64) -> bool {
        self.lock().live.contains_key(&handle)
    }

    /// 存活对象数量（供测试与诊断使用）。
    #[cfg(test)]
    fn len(&self) -> usize {
        self.lock().live.len()
    }
}

// SAFETY: 表只负责"编号 → Box"的搬运，任何时刻只有持锁的一方接触对象，
// 因此不会出现两个线程同时拿到同一个 `&mut T`。对象跨线程创建/销毁本来就是既有契约
// （宿主在调用线程 nativeCreate，在渲染线程 nativeDestroy），表只是把校验补上，
// 不改变对象本身的线程归属。被表收进去的类型（PetModel / Scene / Model）因此不需要
// 单独实现 Send。
unsafe impl<T> Send for HandleTable<T> {}
unsafe impl<T> Sync for HandleTable<T> {}

/// 一次借用的凭证：只要它还在，对象就不会被释放。
pub(crate) struct HandleGuard<'a, T> {
    // 锁在 guard 存活期间一直持有，因此 `ptr` 指向的 Box 不会被移出表或释放。
    _inner: MutexGuard<'a, Inner<T>>,
    ptr: *mut T,
}

impl<T> Deref for HandleGuard<'_, T> {
    type Target = T;

    fn deref(&self) -> &T {
        // SAFETY: `ptr` 指向表内的 Box，表锁由 self 持有，期间无人能取走它。
        unsafe { &*self.ptr }
    }
}

impl<T> DerefMut for HandleGuard<'_, T> {
    fn deref_mut(&mut self) -> &mut T {
        // SAFETY: 同 Deref；`&mut self` 保证同一 guard 不会同时给出两个可变借用。
        unsafe { &mut *self.ptr }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::sync::atomic::{AtomicUsize, Ordering};
    use std::sync::{mpsc, Arc, Barrier};
    use std::thread;
    use std::time::Duration;

    /// 统计析构次数的探针：重复释放会立刻在计数上暴露。
    struct Probe {
        drops: Arc<AtomicUsize>,
        value: i32,
    }

    impl Probe {
        fn new(drops: &Arc<AtomicUsize>, value: i32) -> Self {
            Self {
                drops: Arc::clone(drops),
                value,
            }
        }
    }

    impl Drop for Probe {
        fn drop(&mut self) {
            self.drops.fetch_add(1, Ordering::SeqCst);
        }
    }

    #[test]
    fn insert_then_get_returns_the_value() {
        let table = HandleTable::new();
        let handle = table.insert(KIND_PET_MODEL, 41);
        assert_ne!(handle, 0);
        assert!(is_kind(handle, KIND_PET_MODEL));

        {
            let mut guard = table.get(handle, KIND_PET_MODEL).expect("live handle");
            assert_eq!(*guard, 41);
            *guard += 1;
        }

        let guard = table.get(handle, KIND_PET_MODEL).expect("still live");
        assert_eq!(*guard, 42);
    }

    #[test]
    fn unknown_handle_is_rejected() {
        let table = HandleTable::new();
        let handle = table.insert(KIND_PET_MODEL, 1);

        assert!(table.get(0, KIND_PET_MODEL).is_none());
        assert!(table.get(handle.wrapping_add(1), KIND_PET_MODEL).is_none());
        assert!(table.get(u64::MAX, KIND_PET_MODEL).is_none());
        assert!(table.take(0, KIND_PET_MODEL).is_none());
        assert!(table.take(u64::MAX, KIND_PET_MODEL).is_none());
        // 未知句柄不能被当成"取走"，原对象仍在表里
        assert_eq!(table.len(), 1);
    }

    #[test]
    fn handle_from_another_kind_is_rejected() {
        let models: HandleTable<i32> = HandleTable::new();
        let scenes: HandleTable<i32> = HandleTable::new();
        let model = models.insert(KIND_PET_MODEL, 7);
        let scene = scenes.insert(KIND_SCENE, 8);

        // 两张表的计数器都从 1 开始，标签不同所以句柄不同
        assert_ne!(model, scene);
        assert!(scenes.get(model, KIND_SCENE).is_none());
        assert!(models.get(scene, KIND_PET_MODEL).is_none());
        // 同一张表里类型不符也拒绝
        assert!(models.get(model, KIND_SCENE).is_none());
        assert!(models.take(model, KIND_MODEL).is_none());
        assert_eq!(models.len(), 1);
    }

    #[test]
    fn double_release_is_rejected_and_frees_once() {
        let drops = Arc::new(AtomicUsize::new(0));
        let table = HandleTable::new();
        let handle = table.insert(KIND_PET_MODEL, Probe::new(&drops, 5));

        assert!(table.take(handle, KIND_PET_MODEL).is_some());
        assert_eq!(drops.load(Ordering::SeqCst), 1);

        // 第二次释放既不能成功，也不能再析构一次
        assert!(table.take(handle, KIND_PET_MODEL).is_none());
        assert_eq!(drops.load(Ordering::SeqCst), 1);
        assert!(table.get(handle, KIND_PET_MODEL).is_none());
        assert_eq!(table.len(), 0);
    }

    #[test]
    fn release_after_close_leaves_nothing_behind() {
        let table = HandleTable::new();
        let handle = table.insert(KIND_SCENE, Probe::new(&Arc::new(AtomicUsize::new(0)), 1));

        // 关闭（销毁）之后，旧句柄既不存活也不能重新借出
        assert!(table.take(handle, KIND_SCENE).is_some());
        assert!(table.get(handle, KIND_SCENE).is_none());
        assert!(!table.is_live(handle));

        // 新对象不会复活旧句柄：编号只增不复用
        let fresh = table.insert(KIND_SCENE, Probe::new(&Arc::new(AtomicUsize::new(0)), 2));
        assert_ne!(fresh, handle);
        assert!(table.get(handle, KIND_SCENE).is_none());
        assert!(table.get(fresh, KIND_SCENE).is_some());
    }

    #[test]
    fn stale_handle_never_matches_a_recycled_slot() {
        let table = HandleTable::new();
        let mut stale = Vec::new();
        for i in 0..64 {
            let handle = table.insert(KIND_MODEL, i);
            stale.push(handle);
            assert!(table.take(handle, KIND_MODEL).is_some());
        }
        // 同一批编号再走一轮，旧的句柄依旧全部失效
        for i in 0..64 {
            let handle = table.insert(KIND_MODEL, i);
            assert!(!stale.contains(&handle), "handle {handle} was reused");
            assert!(table.take(handle, KIND_MODEL).is_some());
        }
        for handle in stale {
            assert!(table.get(handle, KIND_MODEL).is_none());
        }
    }

    #[test]
    fn concurrent_validation_agrees_with_liveness() {
        const THREADS: usize = 8;
        let table = Arc::new(HandleTable::new());
        let handle = table.insert(KIND_PET_MODEL, 99);

        let barrier = Arc::new(Barrier::new(THREADS));
        let mut workers = Vec::new();
        for _ in 0..THREADS {
            let table = Arc::clone(&table);
            let barrier = Arc::clone(&barrier);
            workers.push(thread::spawn(move || {
                barrier.wait();
                let mut ok = 0;
                for _ in 0..1_000 {
                    if let Some(guard) = table.get(handle, KIND_PET_MODEL) {
                        assert_eq!(*guard, 99);
                        ok += 1;
                    }
                }
                ok
            }));
        }
        for worker in workers {
            assert_eq!(worker.join().expect("no panic"), 1_000);
        }

        // 释放之后，所有并发校验都必须失败
        assert!(table.take(handle, KIND_PET_MODEL).is_some());
        let barrier = Arc::new(Barrier::new(THREADS));
        let mut workers = Vec::new();
        for _ in 0..THREADS {
            let table = Arc::clone(&table);
            let barrier = Arc::clone(&barrier);
            workers.push(thread::spawn(move || {
                barrier.wait();
                for _ in 0..1_000 {
                    assert!(table.get(handle, KIND_PET_MODEL).is_none());
                }
            }));
        }
        for worker in workers {
            worker.join().expect("no panic");
        }
    }

    #[test]
    fn concurrent_release_succeeds_exactly_once() {
        let drops = Arc::new(AtomicUsize::new(0));
        let table = Arc::new(HandleTable::new());
        let handle = table.insert(KIND_SCENE, Probe::new(&drops, 1));

        let barrier = Arc::new(Barrier::new(8));
        let mut workers = Vec::new();
        for _ in 0..8 {
            let table = Arc::clone(&table);
            let barrier = Arc::clone(&barrier);
            workers.push(thread::spawn(move || {
                barrier.wait();
                usize::from(table.take(handle, KIND_SCENE).is_some())
            }));
        }
        let winners: usize = workers
            .into_iter()
            .map(|worker| worker.join().expect("no panic"))
            .sum();

        assert_eq!(winners, 1, "exactly one release must win");
        assert_eq!(drops.load(Ordering::SeqCst), 1, "object freed once");
    }

    #[test]
    fn release_waits_for_an_active_guard() {
        let table = Arc::new(HandleTable::new());
        let handle = table.insert(KIND_PET_MODEL, 3);

        let guard = table.get(handle, KIND_PET_MODEL).expect("live handle");
        let (done_tx, done_rx) = mpsc::channel();
        let worker = {
            let table = Arc::clone(&table);
            thread::spawn(move || {
                let taken = table.take(handle, KIND_PET_MODEL);
                let _ = done_tx.send(taken.is_some());
            })
        };

        // 借用未结束，释放必须等待
        assert!(done_rx.recv_timeout(Duration::from_millis(100)).is_err());
        drop(guard);
        assert_eq!(done_rx.recv_timeout(Duration::from_secs(5)), Ok(true));
        worker.join().expect("no panic");
        assert!(!table.is_live(handle));
    }
}
