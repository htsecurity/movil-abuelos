import SwiftUI
import MapKit

struct StatusTab: View {
    @EnvironmentObject var store: FamilyStore
    @Binding var showCloud: Bool
    @State private var addingPlace = false

    var body: some View {
        let elder = store.currentElder
        ScrollView {
            VStack(spacing: 16) {
                if !store.hasLiveData {
                    DemoNotice(showCloud: $showCloud)
                }
                CallCard(elder: elder).id("family.call.card")
                ForEach(store.alerts(for: elder.id)) { alert in
                    AlertCard(alert: alert)
                }
                StatusHero(elder: elder, live: store.isLive(elder), cloudOK: store.hasLiveData)
                if store.isLive(elder), FamilyAppsRules.validOwner(elder.id),
                   let cloud = RemoteCloud(url: store.supabaseUrl, key: store.supabaseKey) {
                    ChurchCard(elderID: elder.id, cloud: cloud).id(elder.id)
                }
                LocationCard(elder: elder, zones: store.geofences(for: elder.id),
                             demo: !store.isCloudConfigured && elder.telemetryIsSample,
                             cloudAnswering: store.hasLiveData)
                ExpiredNoticesCard(elder: elder)
                AlbumCard(elder: elder)
                QuietPlacesCard(elder: elder, zones: store.geofences(for: elder.id), adding: $addingPlace)
            }
            .padding(16)
            .padding(.bottom, 24)
        }
        .background(Color(.systemGroupedBackground))
        .refreshable { await store.refresh() }
        .sheet(isPresented: $addingPlace) { AddPlaceSheet(elder: elder) }
    }
}

/// Something worrying she told the voice assistant; "Visto" hides it for the whole family.
struct AlertCard: View {
    @EnvironmentObject var store: FamilyStore
    let alert: ElderAlert

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.title2)
                .foregroundStyle(Brand.danger)
            VStack(alignment: .leading, spacing: 6) {
                Text(alert.title).font(.headline)
                Text(detail)
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                Button("Visto") { store.markAlertSeen(alert) }
                    .font(.footnote.weight(.semibold))
                    .buttonStyle(.bordered)
                    .tint(Brand.danger)
            }
            Spacer(minLength: 0)
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Brand.danger.opacity(0.12), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
        .accessibilityElement(children: .combine)
    }

    private var detail: String {
        let when = alert.createdAt.map { Fmt.relative($0) }
        return [alert.message, when].compactMap { $0 }.filter { !$0.isEmpty }.joined(separator: " · ")
    }
}

struct DemoNotice: View {
    @EnvironmentObject var store: FamilyStore
    @Binding var showCloud: Bool

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            Image(systemName: "testtube.2")
                .font(.title2)
                .foregroundStyle(Brand.radioWarm)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 6) {
                Text("Modo prueba").font(.headline)
                Text(message)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                Button { showCloud = true } label: {
                    Text("Conectar la nube")
                        .font(.subheadline.weight(.semibold))
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.borderedProminent)
                .tint(Brand.photosBlue)
                .foregroundStyle(.white)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.orange.opacity(0.1), in: RoundedRectangle(cornerRadius: 22, style: .continuous))
    }

    private var message: String {
        switch store.cloud {
        case .failed(let why):
            return "La nube no responde bien: \(why) Lo que cambies se guarda en este iPhone."
        default:
            return "Estás viendo datos de ejemplo. Conecta la nube de tu familia para ver su móvil."
        }
    }
}

struct StatusHero: View {
    let elder: ElderProfile
    let live: Bool
    let cloudOK: Bool

    var body: some View {
        Card {
            HStack(spacing: 14) {
                Avatar(name: elder.name, tint: elder.tint, size: 58)
                VStack(alignment: .leading, spacing: 2) {
                    Text(elder.name).font(.title2.bold())
                    Text(subtitle)
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
                Spacer()
            }

            if cloudOK && !live {
                Label("Su móvil todavía no ha enviado datos. Cuando lo haga verás aquí su batería, si se ha levantado y dónde está.", systemImage: "hourglass")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            } else {
            HStack(spacing: 10) {
                StatTile(
                    systemImage: Fmt.batterySymbol(elder.batteryPercent, charging: elder.isCharging),
                    value: "\(elder.batteryPercent) %",
                    caption: elder.isCharging ? "Cargando" : "Batería",
                    tint: Fmt.batteryTint(elder.batteryPercent, charging: elder.isCharging)
                )
                StatTile(
                    systemImage: elder.morningCheckinDone ? "sun.max.fill" : "moon.zzz.fill",
                    value: elder.morningCheckinDone ? "Despierto" : "Aún no",
                    caption: "Hoy",
                    tint: elder.morningCheckinDone ? Brand.callGreen : .orange
                )
                StatTile(
                    systemImage: elder.inQuietMode ? "bell.slash.fill" : "bell.and.waves.left.and.right.fill",
                    value: elder.inQuietMode ? "Vibración" : "Normal",
                    caption: "Zonas y 1 h",
                    tint: elder.inQuietMode ? Brand.quiet : Brand.photosBlue
                )
            }
            }

            Label(freshness, systemImage: live ? "clock" : "testtube.2")
                .font(.footnote)
                .foregroundStyle(.secondary)
        }
    }

    private var subtitle: String {
        elder.deviceName.isEmpty ? "\(elder.age) años" : "\(elder.age) años · \(elder.deviceName)"
    }

    private var freshness: String {
        if !live { return "Datos de ejemplo" }
        guard let at = elder.telemetryUpdatedAt else { return "Recibido de su móvil" }
        return "Actualizado \(Fmt.relative(at))"
    }
}

struct LocationCard: View {
    let elder: ElderProfile
    let zones: [QuietGeofence]
    /// Sample family with no cloud set up: the example pin is fine (and says so).
    let demo: Bool
    /// The cloud answered this session; if not, the map shows the last position received.
    let cloudAnswering: Bool
    @Environment(\.openURL) private var openURL

    var body: some View {
        if elder.hasLiveLocation == true || demo {
            map
        } else {
            // Connected (or connecting) but no recent position from the phone: never show the
            // sample pin, which would look like where they really are.
            Card {
                CardHeader(title: "Ubicación",
                           subtitle: elder.telemetryIsSample
                               ? "Su móvil todavía no ha enviado dónde está. Solo lo hace si se acepta en su móvil, en FAMILIA › Ubicación."
                               : "No hay una posición reciente. Su móvil solo la envía si se ha aceptado en él, en FAMILIA › Ubicación. Después sale aquí en unos minutos, con wifi o GPS.",
                           systemImage: "location.slash", tint: .secondary)
            }
        }
    }

    private var caption: String {
        guard elder.hasLiveLocation == true else { return "Ubicación de ejemplo" }
        return cloudAnswering ? "Posición que envió su móvil" : "Última posición que envió su móvil"
    }

    private var map: some View {
        let coord = CLLocationCoordinate2D(latitude: elder.latitude, longitude: elder.longitude)
        return Card(padding: 0) {
            Map(initialPosition: .region(MKCoordinateRegion(
                center: coord,
                latitudinalMeters: 900, longitudinalMeters: 900
            )), interactionModes: []) {
                ForEach(zones) { z in
                    MapCircle(center: CLLocationCoordinate2D(latitude: z.latitude, longitude: z.longitude),
                              radius: z.radiusMeters)
                        .foregroundStyle(Brand.quiet.opacity(0.18))
                        .stroke(Brand.quiet, lineWidth: 1.5)
                }
                Annotation(elder.name, coordinate: coord, anchor: .bottom) {
                    Avatar(name: elder.name, tint: elder.tint, size: 38)
                        .overlay(Circle().stroke(.white, lineWidth: 3))
                        .shadow(radius: 4, y: 2)
                }
            }
            // Rebuilt (and recentred) when switching grandparent or when a new position arrives.
            .id("\(elder.id)-\(elder.latitude)-\(elder.longitude)")
            .frame(height: 220)

            HStack(spacing: 12) {
                Image(systemName: "location.fill")
                    .foregroundStyle(elder.tint)
                VStack(alignment: .leading, spacing: 2) {
                    Text(elder.locationName).font(.subheadline.weight(.semibold))
                    Text(caption)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                Spacer()
                Button {
                    let q = elder.name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? ""
                    if let url = URL(string: "https://maps.apple.com/?ll=\(elder.latitude),\(elder.longitude)&q=\(q)") {
                        openURL(url)
                    }
                } label: {
                    Label("Mapas", systemImage: "arrow.triangle.turn.up.right.diamond.fill")
                        .font(.footnote.weight(.semibold))
                }
                .buttonStyle(.bordered)
            }
            .padding(14)
        }
        .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
    }
}

struct CallCard: View {
    @EnvironmentObject var store: FamilyStore
    let elder: ElderProfile
    @Environment(\.openURL) private var openURL

    var body: some View {
        let destination = FamilyPhone.url(for: elder.phone)
        Card {
            if let destination {
                Button {
                    guard store.currentElder.id == elder.id,
                          FamilyPhone.url(for: store.currentElder.phone) == destination else {
                        store.showToast("El móvil ha cambiado. Revisa el nombre y el número.", kind: .warning)
                        return
                    }
                    openURL(destination) { accepted in
                        if !accepted { store.showToast("No se pudo abrir Teléfono. Revisa el número.", kind: .warning) }
                    }
                } label: {
                    Label("Llamar a \(elder.name)", systemImage: "phone.fill")
                        .font(.headline)
                        .fixedSize(horizontal: false, vertical: true)
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .buttonStyle(.borderedProminent)
                .tint(Brand.callGreen)
                .foregroundStyle(.white)
            }

            if destination == nil {
                Label(elder.phone.isEmpty ? "Añade su número en «Su móvil» para llamarle por teléfono."
                      : "Revisa su número en «Su móvil» antes de llamar.", systemImage: "phone")
                    .font(.subheadline)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

struct QuietPlacesCard: View {
    @EnvironmentObject var store: FamilyStore
    let elder: ElderProfile
    let zones: [QuietGeofence]
    @Binding var adding: Bool

    var body: some View {
        Card {
            CardHeader(
                title: "Lugares en silencio",
                subtitle: "Al llegar, su móvil pasa a vibración. Al salir vuelve a sonar como siempre.",
                systemImage: "bell.slash.fill",
                tint: Brand.quiet
            )

            if zones.isEmpty {
                Text("Ningún lugar todavía. Por ejemplo, su iglesia o su centro de salud.")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
            }

            ForEach(zones) { z in
                HStack(spacing: 12) {
                    Image(systemName: z.symbol)
                        .font(.body)
                        .foregroundStyle(.white)
                        .frame(width: 34, height: 34)
                        .background(Brand.quiet.gradient, in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(z.name).font(.subheadline.weight(.semibold))
                        Text("\(z.kindLabel) · radio de \(Int(z.radiusMeters)) m")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer()
                    Menu {
                        Button("Quitar este lugar", systemImage: "trash", role: .destructive) {
                            withAnimation { store.deleteGeofence(z) }
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                            .font(.title3)
                            .foregroundStyle(.secondary)
                    }
                    .accessibilityLabel("Opciones de \(z.name)")
                }
            }

            Button {
                adding = true
            } label: {
                Label("Añadir un lugar", systemImage: "plus.circle.fill")
                    .font(.subheadline.weight(.semibold))
            }
            .tint(Brand.quiet)
        }
    }
}

struct AddPlaceSheet: View {
    @EnvironmentObject var store: FamilyStore
    @Environment(\.dismiss) private var dismiss
    let elder: ElderProfile

    @State private var name = ""
    @State private var kind = "church"
    @State private var radius: Double = 90
    @State private var pin: CLLocationCoordinate2D?
    @State private var position: MapCameraPosition = .automatic

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Nombre (p. ej. Parroquia San Pedro)", text: $name)
                    Picker("Tipo", selection: $kind) {
                        Label("Iglesia", systemImage: "building.columns.fill").tag("church")
                        Label("Médico", systemImage: "cross.case.fill").tag("clinic")
                    }
                    .pickerStyle(.segmented)
                }

                Section {
                    MapReader { proxy in
                        Map(position: $position) {
                            if let pin {
                                MapCircle(center: pin, radius: radius)
                                    .foregroundStyle(Brand.quiet.opacity(0.2))
                                    .stroke(Brand.quiet, lineWidth: 2)
                                Marker(name.isEmpty ? "Lugar" : name, coordinate: pin)
                                    .tint(Brand.quiet)
                            }
                        }
                        .onTapGesture { point in
                            if let c = proxy.convert(point, from: .local) {
                                withAnimation(.snappy) { pin = c }
                            }
                        }
                    }
                    .frame(height: 280)
                    .listRowInsets(EdgeInsets())

                    VStack(alignment: .leading) {
                        Text("Radio: \(Int(radius)) m").font(.subheadline)
                        Slider(value: $radius, in: 40...300, step: 10)
                    }
                } header: {
                    Text("Toca el mapa donde está el sitio")
                } footer: {
                    Text(pin == nil
                         ? "Aleja o acerca el mapa con dos dedos y toca encima del edificio."
                         : "No pongas el círculo encima de su casa: allí el móvil dejaría de sonar.")
                }
            }
            .navigationTitle("Nuevo lugar")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancelar") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Guardar") {
                        guard let pin else { return }
                        store.addGeofence(QuietGeofence(
                            elderId: elder.id,
                            name: name.trimmingCharacters(in: .whitespaces),
                            kind: kind, latitude: pin.latitude, longitude: pin.longitude,
                            radiusMeters: radius))
                        dismiss()
                    }
                    .disabled(pin == nil || name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .onAppear {
                position = .region(MKCoordinateRegion(
                    center: CLLocationCoordinate2D(latitude: elder.latitude, longitude: elder.longitude),
                    latitudinalMeters: 1500, longitudinalMeters: 1500))
            }
        }
    }
}
