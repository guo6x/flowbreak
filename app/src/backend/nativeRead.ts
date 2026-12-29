/** Bound read-only bridge requests. A timed-out reply cannot replace a newer snapshot.
 * Never use this for writes: a timed-out command may already have committed on Android. */
export function nativeRead<T>(request: Promise<T>, timeoutMs = 8_000): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const timeout = window.setTimeout(() => reject(new Error('设备响应较慢，请重试。')), timeoutMs);
    request.then(value => {
      window.clearTimeout(timeout);
      resolve(value);
    }, error => {
      window.clearTimeout(timeout);
      reject(error);
    });
  });
}
