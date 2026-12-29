import Slider from '@react-native-community/slider';
import { useEffect, useState } from 'react';
import { Platform, StyleSheet, Switch, Text, View } from 'react-native';
import {
  disable,
  enable,
  getIntensity,
  isEnabled,
  setIntensity,
} from './src/blurRecents';

export default function App() {
  const [blurOn, setBlurOn] = useState(false);
  const [intensity, setIntensityState] = useState(60);

  useEffect(() => {
    setBlurOn(isEnabled());
    setIntensityState(getIntensity());
  }, []);

  if (Platform.OS !== 'android') {
    return (
      <View style={styles.center}>
        <Text>Versi ini hanya untuk Android.</Text>
      </View>
    );
  }

  const onToggle = (value: boolean) => {
    if (value) enable();
    else disable();
    setBlurOn(value);
  };

  return (
    <View style={styles.container}>
      <Text style={styles.title}>Blur di Recents</Text>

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
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    backgroundColor: '#f6f7f9',
    paddingHorizontal: 24,
    paddingTop: 64,
  },
  center: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
  },
  title: {
    fontSize: 22,
    fontWeight: '700',
    marginBottom: 20,
    color: '#1d2330',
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
    fontSize: 16,
    color: '#1d2330',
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
    marginTop: 16,
  },
});
