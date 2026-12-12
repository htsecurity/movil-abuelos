import SwiftUI

struct PhoneTab: View {
    @EnvironmentObject var store: FamilyStore

    var body: some View {
        let elder = store.currentElder
        Form {
            Section {
                PhonePreview(elder: elder, speedDial: store.speedDial(for: elder.id))
                    .frame(maxWidth: .infinity)
                    .listRowBackground(Color.clear)
                    .listRowInsets(EdgeInsets(top: 4, leading: 0, bottom: 4, trailing: 0))
            } footer: {
                Text("Vista previa de su pantalla de inicio. Cambia los botones de abajo y mira cómo queda.")
                    .frame(maxWidth: .infinity, alignment: .center)
                    .multilineTextAlignment(.center)
            }

            HomeButtonsSections()
            RemoteSection()
            RemoteVolumeSection()

            Section {
                LabeledContent("Su número") {
                    TextField("+34 600 000 000", text: store.binding(\.phone, column: nil))
                        .keyboardType(.phonePad)
                        .multilineTextAlignment(.trailing)
                }
                Toggle(isOn: store.binding(\.autoSpeakerphone, column: "auto_speakerphone")) {
                    Label("Manos libres al contestar", systemImage: "speaker.wave.3.fill")
                }
                Toggle(isOn: store.binding(\.blockUnknownCallers, column: "block_unknown_callers")) {
                    Label("Bloquear números desconocidos", systemImage: "phone.down.fill")
                }
                if elder.blockUnknownCallers {
                    DoctorWindowRow(elder: elder)
                }
            } header: {
                Text("Llamadas")
            } footer: {
                Text("Con el bloqueo puesto, su móvil rechaza sin sonar las llamadas de números que no tiene en sus contactos (ni en los suyos ni en los de esta app) y las de número oculto. «Espera al médico» las deja pasar 3 horas.")
            }

            Section {
                TextField("Palabra secreta", text: store.binding(\.secretFamilyWord, column: "secret_family_word"))
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
            } header: {
                Text("Contra estafas")
            } footer: {
                Text("Si le llama un número que no está en sus contactos, su móvil le recuerda que pida esta palabra. Quien no la sepa, no es de la familia.")
            }

            Section {
                SyncStatusLine()
            }
        }
        .toggleStyle(SwitchToggleStyle(tint: Brand.callGreen))
    }
}

struct DoctorWindowRow: View {
    @EnvironmentObject var store: FamilyStore
    let elder: ElderProfile

    var body: some View {
        HStack {
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Espera al médico")
                    Text(elder.doctorWindowOpen
                         ? "Entran desconocidos hasta las \(Fmt.hourMinute(elder.doctorWindowUntil ?? Date()))"
                         : "Deja pasar desconocidos 3 horas")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            } icon: {
                Image(systemName: "stethoscope")
            }
            Spacer()
            if elder.doctorWindowOpen {
                Button("Cerrar") { store.closeDoctorWindow() }
                    .buttonStyle(.bordered)
            } else {
                Button("Abrir") { store.openDoctorWindow() }
                    .buttonStyle(.borderedProminent)
                    .tint(Brand.photosBlue)
            }
        }
    }
}

struct SyncStatusLine: View {
    @EnvironmentObject var store: FamilyStore

    var body: some View {
        switch (store.isCloudConfigured, store.lastElderSync) {
        case (false, _):
            Label("Guardado en este iPhone. Llegará a su móvil cuando conectes la nube.", systemImage: "icloud.slash")
                .foregroundStyle(.orange)
                .font(.footnote)
        case (true, .some(.sent)):
            Label("Enviado. Su móvil lo aplica en unos \(FamilyStore.phoneSyncMinutes) minutos.", systemImage: "checkmark.icloud")
                .foregroundStyle(Brand.callGreen)
                .font(.footnote)
        case (true, .some(.failed(let why))):
            Label("No se pudo enviar: \(why)", systemImage: "exclamationmark.icloud")
                .foregroundStyle(Brand.danger)
                .font(.footnote)
        default:
            Label("Los cambios se envían solos al dejar de escribir.", systemImage: "icloud")
                .foregroundStyle(.secondary)
                .font(.footnote)
        }
    }
}

// MARK: - Phone preview (mirrors Tile.homeTiles in AbueloOS)

struct PhonePreview: View {
    @EnvironmentObject var store: FamilyStore
    let elder: ElderProfile
    let speedDial: [ElderContact]

    /// Page 1 of her home as the new phone draws it: the family's order, 6 cells, MÁS COSAS last
    /// when there are more buttons (spec §6.1).
    private var tiles: [HomeTileLook] {
        HomeOrder.firstPage(store.homeOrder(elder)).map { HomeTileLook.of($0, store: store, elderId: elder.id) }
    }

    var body: some View {
        let width: CGFloat = 236
        VStack(spacing: 0) {
            // Clock band
            TimelineView(.everyMinute) { ctx in
                HStack(alignment: .center, spacing: 8) {
                    Text(Fmt.hourMinute(ctx.date))
                        .font(.system(size: 30, weight: .heavy, design: .rounded))
                        .foregroundStyle(.white)
                    VStack(alignment: .leading, spacing: 0) {
                        Text(Fmt.phoneDate(ctx.date))
                            .foregroundStyle(Color(hex: 0xFDE68A))
                        Text(elder.isCharging ? "Cargando \(elder.batteryPercent) %" : "Batería \(elder.batteryPercent) %")
                            .foregroundStyle(Color(hex: 0x86EFAC))
                    }
                    .font(.system(size: 10, weight: .bold, design: .rounded))
                    Spacer(minLength: 0)
                }
                .padding(.horizontal, 12)
                .padding(.top, 22)
                .padding(.bottom, 10)
                .background(Brand.night)
            }

            VStack(spacing: 6) {
                HStack(spacing: 6) {
                    ForEach(0..<3, id: \.self) { i in
                        let c = i < speedDial.count ? speedDial[i] : nil
                        VStack(spacing: 3) {
                            if let c {
                                Avatar(name: c.name, tint: Brand.speedDial[i],
                                       image: store.contactImage(c) ?? AbueloArt.avatar(for: c.name), size: 26)
                            } else {
                                Circle().fill(Color.secondary.opacity(0.2)).frame(width: 26, height: 26)
                            }
                            Text(c.map { "\(i + 1) · \(FamilyLabels.forDisplay($0.name))" } ?? "\(i + 1) · —")
                                .font(.system(size: 9, weight: .bold, design: .rounded))
                                .lineLimit(1)
                                .minimumScaleFactor(0.6)
                                .foregroundStyle(.black)
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 5)
                        .background(.white, in: RoundedRectangle(cornerRadius: 8))
                        .overlay(RoundedRectangle(cornerRadius: 8).strokeBorder(Brand.speedDial[i], lineWidth: 1.5))
                    }
                }

                let rows = stride(from: 0, to: tiles.count, by: 2).map { Array(tiles[$0..<min($0 + 2, tiles.count)]) }
                VStack(spacing: 6) {
                  ForEach(rows, id: \.first!.id) { row in
                   HStack(spacing: 6) {
                    ForEach(row) { t in
                        VStack(spacing: 4) {
                            Group {
                                if let art = AbueloArt.image(t.art) {
                                    Image(uiImage: art)
                                        .resizable()
                                        .scaledToFit()
                                } else {
                                    Image(systemName: t.symbol)
                                        .font(.system(size: 26, weight: .semibold))
                                        .foregroundStyle(t.color)
                                }
                            }
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            Text(t.label)
                                .font(.system(size: 9, weight: .heavy, design: .rounded))
                                .foregroundStyle(.white)
                                .lineLimit(1)
                                .minimumScaleFactor(0.7)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 4)
                                .background(t.color, in: Capsule())
                        }
                        .padding(5)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(.white, in: RoundedRectangle(cornerRadius: 10))
                        .overlay(RoundedRectangle(cornerRadius: 10).strokeBorder(t.color, lineWidth: 1.5))
                        .transition(.scale.combined(with: .opacity))
                    }
                   }
                   .frame(maxHeight: 132)
                  }
                }
                .frame(maxHeight: .infinity, alignment: .top)
            }
            .padding(8)
            .frame(maxHeight: .infinity, alignment: .top)
            .background(Color(hex: 0xE2E8F0))
        }
        .frame(width: width, height: width * 1.9)
        .clipShape(RoundedRectangle(cornerRadius: 26, style: .continuous))
        .overlay(
            RoundedRectangle(cornerRadius: 26, style: .continuous)
                .strokeBorder(Color.black, lineWidth: 6)
        )
        .shadow(color: .black.opacity(0.2), radius: 14, y: 6)
        .animation(.spring(duration: 0.35), value: tiles.map(\.id))
        .environment(\.colorScheme, .light)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Vista previa: \(tiles.map(\.label).joined(separator: ", "))")
    }
}
