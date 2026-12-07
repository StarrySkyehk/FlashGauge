import SwiftUI

struct BenchmarkConfigSheet: View {
    @Binding var config: BenchmarkConfig
    @Environment(\.dismiss) private var dismiss
    @State private var customSeqMBText: String = ""
    @State private var customRandMBText: String = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("测试模式与方向") {
                    Picker("工作负载", selection: $config.workload) {
                        ForEach(BenchmarkWorkload.allCases) { item in
                            Text(item.displayName).tag(item)
                        }
                    }
                    Picker("读写方向", selection: $config.direction) {
                        ForEach(IODirection.allCases) { item in
                            Text(item.displayName).tag(item)
                        }
                    }
                    if config.workload == .mixedIO {
                        HStack {
                            Text("读占比")
                            Spacer()
                            Text("\(Int(config.mixedReadRatio * 100))% 读 / \(100 - Int(config.mixedReadRatio * 100))% 写")
                                .foregroundColor(FGTheme.readCyan)
                                .monospacedDigit()
                        }
                        Slider(value: $config.mixedReadRatio, in: 0.1...0.9, step: 0.1)
                    }
                }

                Section("顺序读写参数") {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("测试文件大小")
                            Spacer()
                            Text("\(config.sequentialFileSizeMB) MB")
                                .foregroundColor(FGTheme.readCyan)
                                .monospacedDigit()
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(BenchmarkConfig.sequentialFileSizePresetsMB, id: \.self) { mb in
                                    presetChip(
                                        title: mb >= 1024 ? "\(mb / 1024) GB" : "\(mb) MB",
                                        selected: config.sequentialFileSizeMB == mb
                                    ) {
                                        config.sequentialFileSizeMB = mb
                                        customSeqMBText = "\(mb)"
                                    }
                                }
                            }
                        }
                        HStack {
                            Text("自定义 (MB):")
                                .font(.caption)
                                .foregroundColor(FGTheme.textSecondary)
                            TextField("16–16384", text: $customSeqMBText)
                                .keyboardType(.numberPad)
                                .textFieldStyle(.roundedBorder)
                                .onChange(of: customSeqMBText) { newVal in
                                    if let parsed = Int(newVal) {
                                        config.sequentialFileSizeMB = min(max(parsed, 16), 16384)
                                    }
                                }
                        }
                    }

                    Picker("顺序块大小 (Block Size)", selection: $config.sequentialBlockSizeKB) {
                        ForEach(BenchmarkConfig.sequentialBlockSizeOptionsKB, id: \.self) { kb in
                            Text(kb >= 1024 ? "\(kb / 1024) MB" : "\(kb) KB").tag(kb)
                        }
                    }
                }

                Section("随机 4K 参数") {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("随机区域大小")
                            Spacer()
                            Text("\(config.randomFileSizeMB) MB")
                                .foregroundColor(FGTheme.writeEmerald)
                                .monospacedDigit()
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(BenchmarkConfig.randomFileSizePresetsMB, id: \.self) { mb in
                                    presetChip(
                                        title: mb >= 1024 ? "\(mb / 1024) GB" : "\(mb) MB",
                                        selected: config.randomFileSizeMB == mb
                                    ) {
                                        config.randomFileSizeMB = mb
                                        customRandMBText = "\(mb)"
                                    }
                                }
                            }
                        }
                        HStack {
                            Text("自定义 (MB):")
                                .font(.caption)
                                .foregroundColor(FGTheme.textSecondary)
                            TextField("32–4096", text: $customRandMBText)
                                .keyboardType(.numberPad)
                                .textFieldStyle(.roundedBorder)
                                .onChange(of: customRandMBText) { newVal in
                                    if let parsed = Int(newVal) {
                                        config.randomFileSizeMB = min(max(parsed, 32), 4096)
                                    }
                                }
                        }
                    }

                    Picker("并发队列深度 (High QD)", selection: $config.randomQueueDepth) {
                        ForEach(BenchmarkConfig.randomQueueDepthOptions, id: \.self) { qd in
                            Text("Q\(qd)").tag(qd)
                        }
                    }

                    Toggle("同时测试 Q1 与高并发对比", isOn: $config.runHighQDComparison)

                    VStack(alignment: .leading) {
                        HStack {
                            Text("每轮 4K 采样时长")
                            Spacer()
                            Text(String(format: "%.0f 秒", config.randomDurationSeconds))
                                .foregroundColor(FGTheme.readCyan)
                                .monospacedDigit()
                        }
                        Slider(value: $config.randomDurationSeconds, in: 2...20, step: 1)
                    }
                }

                Section("重复统计与抗抖动") {
                    Stepper("重复轮次：\(config.repeatCount) 次", value: $config.repeatCount, in: 1...12)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(BenchmarkConfig.repeatPresets, id: \.self) { n in
                                presetChip(title: "\(n) 次", selected: config.repeatCount == n) {
                                    config.repeatCount = n
                                }
                            }
                        }
                    }

                    Toggle("执行预热轮次（不计入统计）", isOn: $config.warmupPass)

                    Picker("轮间冷却时间", selection: $config.cooldownSeconds) {
                        ForEach(BenchmarkConfig.cooldownOptions, id: \.self) { sec in
                            Text(sec == 0 ? "无等待" : String(format: "%.1f 秒", sec)).tag(sec)
                        }
                    }
                }

                Section("底层 I/O 缓存与落盘策略") {
                    Toggle("绕过系统页缓存 (F_NOCACHE + F_RDAHEAD=0)", isOn: $config.bypassPageCache)

                    Picker("同步刷盘策略", selection: $config.syncPolicy) {
                        ForEach(SyncPolicy.allCases) { policy in
                            Text(policy.displayName).tag(policy)
                        }
                    }
                    Text(config.syncPolicy.shortDescription)
                        .font(.caption)
                        .foregroundColor(FGTheme.textSecondary)
                }

                Section {
                    Button("恢复默认推荐配置") {
                        config = .default
                        customSeqMBText = "\(config.sequentialFileSizeMB)"
                        customRandMBText = "\(config.randomFileSizeMB)"
                    }
                    .foregroundColor(FGTheme.amber)
                }
            }
            .navigationTitle("测速参数配置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
            .onAppear {
                customSeqMBText = "\(config.sequentialFileSizeMB)"
                customRandMBText = "\(config.randomFileSizeMB)"
            }
        }
        .preferredColorScheme(.dark)
    }

    private func presetChip(title: String, selected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.semibold))
                .foregroundColor(selected ? FGTheme.canvas : FGTheme.textPrimary)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(selected ? FGTheme.readCyan : FGTheme.cardElevated)
                .cornerRadius(8)
        }
        .buttonStyle(.plain)
    }
}
