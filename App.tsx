import Slider from '@react-native-community/slider';
import { useCallback, useEffect, useState } from 'react';
import {
  AppState,
  FlatList,
  Platform,
  StyleSheet,
  Switch,
  Text,
  TouchableOpacity,
  View,
} from 'react-native';
import Diagnostics from './src/Diagnostics';
import {
  type AppInfo,
  disable,
  enable,
  getInstalledApps,
  getIntensity,
  getSelectedApps,
  isAccessibilityEnabled,
  isEnabled,
  openAccessibilitySettings,
  setIntensity,
  setSelectedApps,
} from './src/blurRecents';

export default function App() {
  const [screen, setScreen] = useState<'main' | 'diag'>('main');
  const [blurOn, setBlurOn] = useState(false);
  const [intensity, setIntensityState] = useState(60);
  const [accessibilityOn, setAccessibilityOn] = useState(false);
  const [apps, setApps] = useState<AppInfo[]>([]);
  const [selected, setSelected] = useState<string[]>([]);

  const refreshAccessibility = useCallback(() => {
    setAccessibilityOn(isAccessibilityEnabled());
  }, []);

  useEffect(() => {
    setBlurOn(isEnabled());
    setIntensityState(getIntensity());
    setSelected(getSelectedApps());
    setApps(getInstalledApps());
    refreshAccessibility();

    // Status Accessibility diperbarui saat kembali dari pengaturan
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') refreshAccessibility();
    });
    return () => sub.remove();
  }, [refreshAccessibility]);

  if (Platform.OS !== 'android') {
    return (
      <View style={styles.center}>
        <Text>Versi ini hanya untuk Android.</Text>
      </View>
    );
  }

  if (screen === 'diag') {
    return <Diagnostics onBack={() => setScreen('main')} />;
  }

  const onToggle = (value: boolean) => {
    if (value) enable();
    else disable();
    setBlurOn(value);
  };

  const toggleApp = (packageName: string, value: boolean) => {
    const next = value
      ? [...selected, packageName]
      : selected.filter((p) => p !== packageName);
    setSelected(next);
    setSelectedApps(next);
  };

  const header = (
    <View>
      <View style={styles.titleRow}>
        <Text style={styles.title}>Blur di Recents</Text>
        <TouchableOpacity
          onPress={() => setScreen('diag')}
          hitSlop={{ top: 10, bottom: 10, left: 12, right: 12 }}
        >
          <Text style={styles.diagLink}>Diagnostik</Text>
        </TouchableOpacity>
      </View>

      <View style={styles.row}>
        <Text style={styles.label}>Aktifkan blur</Text>
        <Switch value={blurOn} onValueChange={onToggle} />
      </View>

      <View style={styles.row}>
        <Text style={styles.label}>Status</Text>
        <Text style={blurOn ? styles.statusOn : styles.statusOff}>
          {blurOn ? 'Aktif' : 'Nonaktif'}
        </Text>
      </View>

      <View style={styles.sliderBox}>
        <View style={styles.sliderHead}>
          <Text style={styles.label}>Intensitas blur</Text>
          <Text style={styles.value}>{Math.round(intensity)}</Text>
        </View>
        <Slider
          minimumValue={0}
          maximumValue={100}
          step={1}
          value={intensity}
          minimumTrackTintColor="#2f6fed"
          onValueChange={setIntensityState}
          onSlidingComplete={setIntensity}
        />
        <View style={styles.scale}>
          <Text style={styles.muted}>Ringan</Text>
          <Text style={styles.muted}>Berat</Text>
        </View>
      </View>

      <View style={styles.card}>
        <Text style={styles.muted}>Contoh data sensitif</Text>
        <Text style={styles.balance}>Rp 12.500.000</Text>
      </View>

      <Text style={styles.hint}>
        Tekan Home, lalu buka Recents untuk melihat hasilnya.
      </Text>

      <Text style={styles.section}>Blur aplikasi lain</Text>

      <View style={styles.row}>
        <Text style={styles.label}>Izin Accessibility</Text>
        <Text style={accessibilityOn ? styles.statusOn : styles.statusOff}>
          {accessibilityOn ? 'Aktif' : 'Belum aktif'}
        </Text>
      </View>

      <TouchableOpacity style={styles.button} onPress={openAccessibilitySettings}>
        <Text style={styles.buttonText}>Buka pengaturan Accessibility</Text>
      </TouchableOpacity>

      <Text style={styles.hint}>
        Recents akan diblur hanya untuk app yang dipilih di bawah.
      </Text>

      <View style={styles.sectionRow}>
        <Text style={styles.sectionInline}>Pilih app</Text>
        <Text style={styles.count}>{selected.length} dipilih</Text>
      </View>
    </View>
  );

  return (
    <FlatList
      style={styles.container}
      contentContainerStyle={styles.content}
      data={apps}
      keyExtractor={(item) => item.packageName}
      ListHeaderComponent={header}
      renderItem={({ item }) => (
        <View style={styles.row}>
          <Text style={styles.label} numberOfLines={1}>
            {item.label}
          </Text>
          <Switch
            value={selected.includes(item.packageName)}
            onValueChange={(v) => toggleApp(item.packageName, v)}
          />
        </View>
      )}
    />
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#f6f7f9',
  },
  content: {
    paddingHorizontal: 24,
    paddingTop: 64,
    paddingBottom: 40,
  },
  center: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  titleRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'baseline',
    marginBottom: 20,
  },
  title: {
    fontSize: 22,
    fontWeight: '700',
    color: '#1d2330',
  },
  diagLink: {
    fontSize: 15,
    fontWeight: '600',
    color: '#2f6fed',
    paddingLeft: 12,
  },
  section: {
    fontSize: 16,
    fontWeight: '700',
    marginTop: 24,
    marginBottom: 10,
    color: '#1d2330',
  },
  sectionRow: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    marginTop: 24,
    marginBottom: 10,
  },
  sectionInline: {
    fontSize: 16,
    fontWeight: '700',
    color: '#1d2330',
  },
  count: {
    fontSize: 13,
    fontWeight: '600',
    color: '#2f6fed',
  },
  row: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
    backgroundColor: '#ffffff',
    padding: 14,
    borderRadius: 12,
    marginBottom: 10,
  },
  sliderBox: {
    backgroundColor: '#ffffff',
    padding: 14,
    borderRadius: 12,
    marginBottom: 10,
  },
  sliderHead: {
    flexDirection: 'row',
    justifyContent: 'space-between',
    alignItems: 'center',
  },
  scale: {
    flexDirection: 'row',
    justifyContent: 'space-between',
  },
  label: {
    flex: 1,
    fontSize: 16,
    color: '#1d2330',
    marginRight: 12,
  },
  value: {
    fontSize: 16,
    fontWeight: '700',
    color: '#2f6fed',
  },
  statusOn: {
    fontSize: 15,
    fontWeight: '600',
    color: '#1f9d55',
  },
  statusOff: {
    fontSize: 15,
    color: '#5d6676',
  },
  button: {
    backgroundColor: '#2f6fed',
    padding: 12,
    borderRadius: 10,
    alignItems: 'center',
    marginBottom: 10,
  },
  buttonText: {
    color: '#ffffff',
    fontSize: 15,
    fontWeight: '600',
  },
  card: {
    backgroundColor: '#ffffff',
    padding: 16,
    borderRadius: 12,
    marginTop: 8,
  },
  muted: {
    fontSize: 13,
    color: '#5d6676',
  },
  balance: {
    fontSize: 22,
    fontWeight: '700',
    marginTop: 4,
    color: '#1d2330',
  },
  hint: {
    fontSize: 14,
    color: '#5d6676',
    marginTop: 8,
  },
});
