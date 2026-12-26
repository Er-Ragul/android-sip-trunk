/**
 * PermissionCard (Vanilla JavaScript)
 *
 * Configures Automatic Call Attending (auto-answer incoming SIM calls, ring delay,
 * offline fallback behavior, and live auto-attend stats) plus Android call/audio permissions.
 */

import React from "react";
import { StyleSheet, Switch, Text, TouchableOpacity, View } from "react-native";
import { COLORS } from "../styles/theme";

const PERMISSION_LABELS = [
  { key: "READ_PHONE_STATE", label: "Phone State" },
  { key: "ANSWER_PHONE_CALLS", label: "Answer Calls" },
  { key: "READ_CALL_LOG", label: "Caller ID" },
  { key: "RECORD_AUDIO", label: "Microphone" },
  { key: "CALL_PHONE", label: "Call Control" },
];

const DELAY_PRESETS = [
  { label: "Instant", ms: 0 },
  { label: "1.5s", ms: 1500 },
  { label: "3s", ms: 3000 },
  { label: "5s", ms: 5000 },
];

export function PermissionCard({
  handleCallsAllowed,
  autoAnswerEnabled,
  autoAnswerDelayMs,
  requireBackendOnline,
  attendedCallsCount,
  lastAttendedCaller,
  permissions,
  onToggleHandleCalls,
  onToggleAutoAnswer,
  onSelectAutoAnswerDelay,
  onToggleRequireBackendOnline,
  onRequestPermissions,
  onRequestDialerRole,
}) {
  const autoAttendActive = Boolean(handleCallsAllowed && autoAnswerEnabled);
  const delayLabel =
    autoAnswerDelayMs === 0
      ? "Instant"
      : `${(Number(autoAnswerDelayMs || 0) / 1000).toFixed(autoAnswerDelayMs % 1000 === 0 ? 0 : 1)}s delay`;

  return (
    <View style={styles.card}>
      <View style={styles.headerRow}>
        <Text style={styles.sectionTitle}>1. Automatic Call Attending</Text>
        <View style={[styles.statusPill, autoAttendActive ? styles.statusPillOn : styles.statusPillOff]}>
          <Text style={[styles.statusPillText, autoAttendActive ? styles.statusPillTextOn : styles.statusPillTextOff]}>
            {autoAttendActive ? `AUTO ON • ${delayLabel}` : "AUTO OFF"}
          </Text>
        </View>
      </View>

      <Text style={styles.subtitle}>
        Automatically attend incoming SIM cellular calls after your chosen ring delay and bridge
        them to the Tamil Voice AI assistant (persisted across restarts).
      </Text>

      <View style={styles.toggleRow}>
        <View style={styles.toggleTextWrap}>
          <Text style={styles.toggleLabel}>Allow App to Handle Incoming Calls</Text>
          <Text style={styles.toggleHint}>
            {handleCallsAllowed
              ? "Enabled: App monitors incoming SIM calls and routes answered calls to AI."
              : "Disabled: Incoming SIM calls ring normally on your phone."}
          </Text>
        </View>
        <Switch
          value={handleCallsAllowed}
          onValueChange={onToggleHandleCalls}
          trackColor={{ false: "#334155", true: "#0EA5E9" }}
          thumbColor={handleCallsAllowed ? "#E0F2FE" : "#CBD5E1"}
        />
      </View>

      <View style={styles.toggleRow}>
        <View style={styles.toggleTextWrap}>
          <Text style={styles.toggleLabel}>Automatic Call Attending (Auto-Answer)</Text>
          <Text style={styles.toggleHint}>
            {autoAnswerEnabled
              ? `Automatically picks up incoming SIM calls after ${delayLabel}.`
              : "Manual only: Incoming calls will notify you to tap Answer."}
          </Text>
        </View>
        <Switch
          value={autoAnswerEnabled}
          onValueChange={onToggleAutoAnswer}
          trackColor={{ false: "#334155", true: "#22C55E" }}
          thumbColor={autoAnswerEnabled ? "#DCFCE7" : "#CBD5E1"}
        />
      </View>

      <View style={styles.delayBlock}>
        <Text style={styles.delayLabel}>Auto-Answer Ring Delay</Text>
        <View style={styles.delayRow}>
          {DELAY_PRESETS.map((preset) => {
            const active = Number(autoAnswerDelayMs) === preset.ms;
            return (
              <TouchableOpacity
                key={preset.ms}
                style={[styles.delayChip, active && styles.delayChipActive]}
                onPress={() => onSelectAutoAnswerDelay(preset.ms)}
              >
                <Text style={[styles.delayChipText, active && styles.delayChipTextActive]}>
                  {preset.label}
                </Text>
              </TouchableOpacity>
            );
          })}
        </View>
      </View>

      <View style={styles.toggleRow}>
        <View style={styles.toggleTextWrap}>
          <Text style={styles.toggleLabel}>Only Auto-Answer When AI Server Online</Text>
          <Text style={styles.toggleHint}>
            {requireBackendOnline
              ? "Skips auto-answer if AI backend is unreachable."
              : "Still auto-attends calls if backend is offline (always respects ENABLE_CELLULAR_CALLS=false)."}
          </Text>
        </View>
        <Switch
          value={requireBackendOnline}
          onValueChange={onToggleRequireBackendOnline}
          trackColor={{ false: "#334155", true: "#8B5CF6" }}
          thumbColor={requireBackendOnline ? "#EDE9FE" : "#CBD5E1"}
        />
      </View>

      {attendedCallsCount > 0 ? (
        <View style={styles.statsBar}>
          <Text style={styles.statsText}>
            Auto-attended calls: <Text style={styles.statsBold}>{attendedCallsCount}</Text>
            {lastAttendedCaller ? ` • Last: ${lastAttendedCaller}` : ""}
          </Text>
        </View>
      ) : null}

      <View style={styles.badgeGrid}>
        {PERMISSION_LABELS.map((item) => {
          const granted = Boolean(permissions && permissions[item.key]);
          return (
            <View
              key={item.key}
              style={[styles.badge, granted ? styles.badgeOk : styles.badgePending]}
            >
              <Text style={[styles.badgeText, granted ? styles.badgeTextOk : styles.badgeTextPending]}>
                {granted ? "✓ " : "• "}
                {item.label}
              </Text>
            </View>
          );
        })}
      </View>

      <View style={styles.buttonRow}>
        <TouchableOpacity style={styles.primaryBtn} onPress={onRequestPermissions}>
          <Text style={styles.primaryBtnText}>Grant Android Permissions</Text>
        </TouchableOpacity>
        <TouchableOpacity style={styles.secondaryBtn} onPress={onRequestDialerRole}>
          <Text style={styles.secondaryBtnText}>InCall Dialer Role</Text>
        </TouchableOpacity>
      </View>
    </View>
  );
}

const styles = StyleSheet.create({
  card: {
    backgroundColor: COLORS.card,
    borderRadius: 14,
    borderWidth: 1,
    borderColor: COLORS.cardBorder,
    padding: 16,
    marginBottom: 14,
  },
  headerRow: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    gap: 8,
    marginBottom: 4,
  },
  sectionTitle: {
    color: COLORS.textPrimary,
    fontSize: 16,
    fontWeight: "700",
    flexShrink: 1,
  },
  statusPill: {
    paddingHorizontal: 9,
    paddingVertical: 4,
    borderRadius: 999,
    borderWidth: 1,
  },
  statusPillOn: {
    backgroundColor: "rgba(34, 197, 94, 0.16)",
    borderColor: "rgba(34, 197, 94, 0.5)",
  },
  statusPillOff: {
    backgroundColor: COLORS.surface,
    borderColor: COLORS.cardBorder,
  },
  statusPillText: {
    fontSize: 10.5,
    fontWeight: "700",
  },
  statusPillTextOn: {
    color: "#86EFAC",
  },
  statusPillTextOff: {
    color: COLORS.textSecondary,
  },
  subtitle: {
    color: COLORS.textSecondary,
    fontSize: 12.5,
    lineHeight: 18,
    marginBottom: 12,
  },
  toggleRow: {
    flexDirection: "row",
    alignItems: "center",
    justifyContent: "space-between",
    backgroundColor: COLORS.surface,
    borderRadius: 10,
    padding: 12,
    marginBottom: 10,
  },
  toggleTextWrap: {
    flex: 1,
    paddingRight: 10,
  },
  toggleLabel: {
    color: COLORS.textPrimary,
    fontSize: 13.5,
    fontWeight: "600",
  },
  toggleHint: {
    color: COLORS.textSecondary,
    fontSize: 11.5,
    marginTop: 2,
  },
  delayBlock: {
    backgroundColor: COLORS.surface,
    borderRadius: 10,
    padding: 12,
    marginBottom: 10,
  },
  delayLabel: {
    color: COLORS.textPrimary,
    fontSize: 13,
    fontWeight: "600",
    marginBottom: 8,
  },
  delayRow: {
    flexDirection: "row",
    gap: 8,
  },
  delayChip: {
    flex: 1,
    paddingVertical: 7,
    borderRadius: 8,
    borderWidth: 1,
    borderColor: COLORS.cardBorder,
    backgroundColor: COLORS.card,
    alignItems: "center",
  },
  delayChipActive: {
    backgroundColor: "rgba(56, 189, 248, 0.18)",
    borderColor: COLORS.accent,
  },
  delayChipText: {
    color: COLORS.textSecondary,
    fontSize: 12.5,
    fontWeight: "600",
  },
  delayChipTextActive: {
    color: COLORS.accent,
    fontWeight: "700",
  },
  statsBar: {
    backgroundColor: "rgba(56, 189, 248, 0.1)",
    borderColor: "rgba(56, 189, 248, 0.3)",
    borderWidth: 1,
    borderRadius: 9,
    paddingHorizontal: 12,
    paddingVertical: 8,
    marginBottom: 12,
  },
  statsText: {
    color: COLORS.textSecondary,
    fontSize: 12,
  },
  statsBold: {
    color: COLORS.textPrimary,
    fontWeight: "700",
  },
  badgeGrid: {
    flexDirection: "row",
    flexWrap: "wrap",
    gap: 6,
    marginBottom: 12,
  },
  badge: {
    paddingHorizontal: 9,
    paddingVertical: 4,
    borderRadius: 999,
    borderWidth: 1,
  },
  badgeOk: {
    backgroundColor: "rgba(34, 197, 94, 0.14)",
    borderColor: "rgba(34, 197, 94, 0.45)",
  },
  badgePending: {
    backgroundColor: "rgba(245, 158, 11, 0.12)",
    borderColor: "rgba(245, 158, 11, 0.35)",
  },
  badgeText: {
    fontSize: 11.5,
    fontWeight: "600",
  },
  badgeTextOk: {
    color: "#86EFAC",
  },
  badgeTextPending: {
    color: "#FCD34D",
  },
  buttonRow: {
    flexDirection: "row",
    gap: 8,
  },
  primaryBtn: {
    flex: 1,
    backgroundColor: COLORS.accent,
    borderRadius: 9,
    paddingVertical: 10,
    alignItems: "center",
  },
  primaryBtnText: {
    color: "#082F49",
    fontWeight: "700",
    fontSize: 13,
  },
  secondaryBtn: {
    backgroundColor: COLORS.surface,
    borderColor: COLORS.cardBorder,
    borderWidth: 1,
    borderRadius: 9,
    paddingVertical: 10,
    paddingHorizontal: 12,
    alignItems: "center",
  },
  secondaryBtnText: {
    color: COLORS.textPrimary,
    fontWeight: "600",
    fontSize: 12.5,
  },
});
