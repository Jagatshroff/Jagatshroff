import * as Application from 'expo-application';
import * as Haptics from 'expo-haptics';
import { StatusBar } from 'expo-status-bar';
import * as WebBrowser from 'expo-web-browser';
import {
  Pressable,
  ScrollView,
  StyleSheet,
  Text,
  useColorScheme,
  View,
} from 'react-native';

// Public page URLs are inlined by Metro at bundle time from EXPO_PUBLIC_*
// variables. They are ordinary web addresses, never secrets.
const PRIVACY_URL = process.env.EXPO_PUBLIC_PRIVACY_POLICY_URL ?? '';
const DELETION_URL = process.env.EXPO_PUBLIC_ACCOUNT_DELETION_URL ?? '';

const ORANGE = '#FF6A00';

const palette = {
  light: {
    background: '#F5F5F7',
    card: '#FFFFFF',
    text: '#111111',
    secondary: '#6E6E73',
    separator: '#E5E5EA',
  },
  dark: {
    background: '#000000',
    card: '#1C1C1E',
    text: '#F5F5F7',
    secondary: '#98989D',
    separator: '#2C2C2E',
  },
};

const WHATS_NEW = [
  'A seven-day streak that shows each day at a glance.',
  'Report a leaderboard name that breaks the rules.',
  'Break the Cycle and code entry screens are hidden from screenshots.',
];

export default function App() {
  const scheme = useColorScheme() === 'dark' ? 'dark' : 'light';
  const colors = palette[scheme];

  const version = Application.nativeApplicationVersion ?? '—';
  const build = Application.nativeBuildVersion ?? '—';

  const open = async (url: string) => {
    if (!url) return;
    await Haptics.selectionAsync();
    await WebBrowser.openBrowserAsync(url, {
      toolbarColor: colors.card,
      controlsColor: ORANGE,
    });
  };

  return (
    <View style={[styles.root, { backgroundColor: colors.background }]}>
      <StatusBar style={scheme === 'dark' ? 'light' : 'dark'} />
      <ScrollView contentContainerStyle={styles.content}>
        <Text style={[styles.title, { color: colors.text }]} accessibilityRole="header">
          About Ascend
        </Text>
        <Text style={[styles.subtitle, { color: colors.secondary }]}>
          Plan the day, keep the streak, protect your focus.
        </Text>

        <Section label="This version" colors={colors}>
          <Row label="Version" value={version} colors={colors} />
          <Row label="Build" value={build} colors={colors} last />
        </Section>

        <Section label="What's new" colors={colors}>
          {WHATS_NEW.map((item, index) => (
            <View
              key={item}
              style={[
                styles.row,
                styles.listRow,
                index < WHATS_NEW.length - 1 && {
                  borderBottomColor: colors.separator,
                  borderBottomWidth: StyleSheet.hairlineWidth,
                },
              ]}
            >
              <View style={styles.dot} />
              <Text style={[styles.body, { color: colors.text }]}>{item}</Text>
            </View>
          ))}
        </Section>

        {(PRIVACY_URL || DELETION_URL) && (
          <Section label="Your data" colors={colors}>
            {PRIVACY_URL ? (
              <LinkRow
                label="Privacy policy"
                onPress={() => open(PRIVACY_URL)}
                colors={colors}
                last={!DELETION_URL}
              />
            ) : null}
            {DELETION_URL ? (
              <LinkRow
                label="How to delete your account"
                onPress={() => open(DELETION_URL)}
                colors={colors}
                last
              />
            ) : null}
          </Section>
        )}

        <Text style={[styles.footnote, { color: colors.secondary }]}>
          No ads. No tracking. Your plans stay yours.
        </Text>
      </ScrollView>
    </View>
  );
}

type Colors = (typeof palette)['light'];

function Section({
  label,
  colors,
  children,
}: {
  label: string;
  colors: Colors;
  children: React.ReactNode;
}) {
  return (
    <View style={styles.section}>
      <Text style={[styles.sectionLabel, { color: colors.secondary }]}>
        {label.toUpperCase()}
      </Text>
      <View style={[styles.card, { backgroundColor: colors.card }]}>{children}</View>
    </View>
  );
}

function Row({
  label,
  value,
  colors,
  last,
}: {
  label: string;
  value: string;
  colors: Colors;
  last?: boolean;
}) {
  return (
    <View
      style={[
        styles.row,
        !last && { borderBottomColor: colors.separator, borderBottomWidth: StyleSheet.hairlineWidth },
      ]}
    >
      <Text style={[styles.body, { color: colors.text }]}>{label}</Text>
      <Text style={[styles.value, { color: colors.secondary }]}>{value}</Text>
    </View>
  );
}

function LinkRow({
  label,
  onPress,
  colors,
  last,
}: {
  label: string;
  onPress: () => void;
  colors: Colors;
  last?: boolean;
}) {
  return (
    <Pressable
      onPress={onPress}
      accessibilityRole="link"
      android_ripple={{ color: colors.separator }}
      style={[
        styles.row,
        styles.tapTarget,
        !last && { borderBottomColor: colors.separator, borderBottomWidth: StyleSheet.hairlineWidth },
      ]}
    >
      <Text style={[styles.body, { color: ORANGE }]}>{label}</Text>
      <Text style={[styles.value, { color: colors.secondary }]}>›</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1 },
  content: { paddingHorizontal: 16, paddingTop: 56, paddingBottom: 48 },
  title: { fontSize: 34, fontWeight: '700', letterSpacing: 0.4 },
  subtitle: { fontSize: 17, marginTop: 8, lineHeight: 24 },
  section: { marginTop: 32 },
  sectionLabel: { fontSize: 13, letterSpacing: 0.5, marginBottom: 8, marginLeft: 16 },
  card: { borderRadius: 12, overflow: 'hidden' },
  row: {
    flexDirection: 'row',
    alignItems: 'center',
    justifyContent: 'space-between',
    paddingHorizontal: 16,
    paddingVertical: 12,
    gap: 12,
  },
  listRow: { justifyContent: 'flex-start' },
  tapTarget: { minHeight: 48 },
  body: { fontSize: 17, lineHeight: 22, flexShrink: 1 },
  value: { fontSize: 17 },
  dot: { width: 8, height: 8, borderRadius: 4, backgroundColor: ORANGE },
  footnote: { fontSize: 13, textAlign: 'center', marginTop: 32 },
});
