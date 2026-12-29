import { useCallback, useEffect, useRef, useState } from 'react';
import {
  AppState,
  Platform,
  ScrollView,
  StyleSheet,
  Text,
  TouchableOpacity,
  View,
} from 'react-native';
import {
  clearDiagLog,
  copyText,
  getDiagInfo,
  getDiagLog,
  shareText,
  type DiagInfo,
} from './blurRecents';

const EMPTY_INFO: DiagInfo = {
  appVersion: '?',
  androidRelease: '?',
  sdk: 0,
  serviceEnabled: false,
  canTakeScreenshot: false,
};

type Props = {
  onBack: () => void;
};

export default function Diagnostics({ onBack }: Props) {
  const [info, setInfo] = useState<DiagInfo>(EMPTY_INFO);
  const [log, setLog] = useState('');
  const [copied, setCopied] = useState(false);
  const logScroll = useRef<ScrollView>(null);
  const copiedTimer = useRef<ReturnType<typeof setTimeout> | null>(null);

  const refresh = useCallback(() => {
    setInfo(getDiagInfo());
    setLog(getDiagLog());
  }, []);

  useEffect(() => {
    refresh();
    // Segarkan saat kembali dari Recents / jendela lain
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') refresh();
    });
    return () => {
      sub.remove();
      if (copiedTimer.current) clearTimeout(copiedTimer.current);
    };
  }, [refresh]);

  const hasLog = log.length > 0;

  const onCopy = () => {
    if (!hasLog) return;
    if (copyText(log)) {
      setCopied(true);
      if (copiedTimer.current) clearTimeout(copiedTimer.current);
      copiedTimer.current = setTimeout(() => setCopied(false), 1600);
    }
  };

  const onShare = () => {
    if (!hasLog) return;
    shareText('Log Blur Recents', log);
  };

  const onClear = () => {
    clearDiagLog();
    setLog('');
    setCopied(false);
  };

  const shotAvailable = info.serviceEnabled && info.canTakeScreenshot;
  const shotText = !info.serviceEnabled
    ? 'Belum aktif'
    : info.canTakeScreenshot
      ? 'Tersedia'
      : 'Tidak tersedia';

  return (
    <View style={styles.container}>
      <ScrollView contentContainerStyle={styles.content}>
        <TouchableOpacity
          onPress={onBack}
          hitSlop={{ top: 12, bottom: 12, left: 12, right: 12 }}
          style={styles.back}
        >
          <Text style={styles.backText}>‹ Kembali</Text>
        </TouchableOpacity>

        <Text style={styles.title}>Diagnostik</Text>

        <View style={styles.summary}>
          <View style={styles.kv}>
            <Text style={styles.k}>Versi aplikasi</Text>
            <Text style={styles.v}>{info.appVersion}</Text>
          </View>
          <View style={styles.kv}>
            <Text style={styles.k}>Android</Text>
            <Text style={styles.v}>{info.androidRelease}</Text>
          </View>
          <View style={styles.kv}>
            <Text style={styles.k}>Ambil screenshot</Text>
            <Text style={[styles.v, shotAvailable && styles.ok]}>{shotText}</Text>
          </View>
          <View style={[styles.kv, styles.kvLast]}>
            <Text style={styles.k}>Layanan</Text>
            <Text style={[styles.v, info.serviceEnabled && styles.ok]}>
              {info.serviceEnabled ? 'Aktif' : 'Nonaktif'}
            </Text>
          </View>
        </View>

        <View style={styles.sectionRow}>
          <Text style={styles.sectionInline}>Log terakhir</Text>
          <TouchableOpacity
            onPress={onClear}
            disabled={!hasLog}
            hitSlop={{ top: 10, bottom: 10, left: 12, right: 12 }}
          >
            <Text style={[styles.clear, !hasLog && styles.faded]}>Bersihkan</Text>
          </TouchableOpacity>
        </View>

        <View style={styles.logBox}>
          {hasLog ? (
            <ScrollView
              ref={logScroll}
              nestedScrollEnabled
              onContentSizeChange={() =>
                logScroll.current?.scrollToEnd({ animated: false })
              }
            >
              <Text style={styles.logText}>{log}</Text>
            </ScrollView>
          ) : (
            <Text style={styles.empty}>
              Belum ada log. Buka Recents dulu, lalu kembali ke layar ini.
            </Text>
          )}
        </View>
        <Text style={styles.hint}>
          Log juga tersimpan ke file di HP, jadi tetap ada walau aplikasi ditutup.
        </Text>

        <View style={styles.actions}>
          <TouchableOpacity
            style={[styles.button, !hasLog && styles.disabled]}
            onPress={onCopy}
            disabled={!hasLog}
          >
            <Text style={styles.buttonText}>{copied ? 'Tersalin ✓' : 'Salin log'}</Text>
          </TouchableOpacity>
          <TouchableOpacity
            style={[styles.button, styles.buttonOutline, !hasLog && styles.disabled]}
            onPress={onShare}
            disabled={!hasLog}
          >
            <Text style={[styles.buttonText, styles.buttonTextOutline]}>Bagikan</Text>
          </TouchableOpacity>
        </View>

        <Text style={styles.foot}>
          Isi log hanya status layanan dan hasil deteksi kartu, bukan isi layar app lain.
        </Text>
      </ScrollView>
    </View>
  );
}

const mono = Platform.select({ android: 'monospace', default: 'Courier' });

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#f6f7f9',
  },
  content: {
    paddingHorizontal: 24,
    paddingTop: 56,
    paddingBottom: 24,
  },
  back: {
    alignSelf: 'flex-start',
    marginBottom: 10,
  },
  backText: {
    fontSize: 15,
    fontWeight: '600',
    color: '#2f6fed',
  },
  title: {
    fontSize: 22,
    fontWeight: '700',
    color: '#1d2330',
    marginBottom: 14,
  },
  summary: {
    backgroundColor: '#ffffff',
    borderRadius: 12,
    paddingHorizontal: 14,
  },
  kv: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    paddingVertical: 10,
    borderBottomWidth: StyleSheet.hairlineWidth,
    borderBottomColor: '#e3e7ee',
  },
  kvLast: {
    borderBottomWidth: 0,
  },
  k: {
    fontSize: 14,
    color: '#1d2330',
  },
  v: {
    fontSize: 14,
    fontWeight: '600',
    color: '#1d2330',
  },
  ok: {
    color: '#1f9d55',
  },
  sectionRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginTop: 16,
    marginBottom: 8,
  },
  sectionInline: {
    fontSize: 16,
    fontWeight: '700',
    color: '#1d2330',
  },
  clear: {
    fontSize: 13,
    fontWeight: '600',
    color: '#2f6fed',
  },
  faded: {
    opacity: 0.4,
  },
  logBox: {
    backgroundColor: '#ffffff',
    borderRadius: 12,
    paddingHorizontal: 12,
    paddingVertical: 10,
    height: 215,
  },
  logText: {
    fontFamily: mono,
    fontSize: 10,
    lineHeight: 15,
    color: '#333b4a',
  },
  empty: {
    fontSize: 13,
    lineHeight: 19,
    color: '#5d6676',
  },
  hint: {
    fontSize: 13,
    color: '#5d6676',
    marginTop: 8,
    lineHeight: 18,
  },
  actions: {
    marginTop: 10,
  },
  button: {
    backgroundColor: '#2f6fed',
    paddingVertical: 11,
    paddingHorizontal: 12,
    borderRadius: 10,
    alignItems: 'center',
    marginBottom: 8,
  },
  buttonOutline: {
    backgroundColor: '#ffffff',
    borderWidth: 1.5,
    borderColor: '#2f6fed',
    paddingVertical: 9.5,
    marginBottom: 0,
  },
  disabled: {
    opacity: 0.45,
  },
  buttonText: {
    color: '#ffffff',
    fontSize: 15,
    fontWeight: '600',
  },
  buttonTextOutline: {
    color: '#2f6fed',
  },
  foot: {
    fontSize: 12,
    color: '#8a93a3',
    lineHeight: 16,
    marginTop: 10,
  },
});
