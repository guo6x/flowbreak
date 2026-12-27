import { NativeFlow, type RestoreResult } from './nativeFlow';
import { useStore } from '../hooks/useStore';

// Room and native settings are already durable. Keep the native receipt until
// the WebView has also persisted the profile, including the paused switch.
export async function acceptRestore(result: RestoreResult) {
  const current = useStore.getState();
  current.setMonitoring(false);
  current.updateProfile(result.profile);
  useStore.setState({
    points: result.points ?? current.points,
    streak: result.streak ?? current.streak,
    blockState: 'IDLE', graceUntil: 0, blockedPackage: '', continuousSessionSeconds: 0,
    serviceError: '', restNotice: '', snoozeUntil: 0,
  });
  await NativeFlow.acknowledgeBackup({ id: result.id });
}
