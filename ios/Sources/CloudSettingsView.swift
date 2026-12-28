import SwiftUI

struct CloudSettingsView: View {
    @EnvironmentObject var store: FamilyStore
    @Environment(\.dismiss) private var dismiss
    @State private var url = ""
    @State private var key = ""
    @State private var busy = false
    @State private var confirmReset = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    statusRow
                } footer: {
                    Text("La nube es el buzón entre este iPhone y los móviles de los abuelos: aquí dejas contactos, medicinas y ajustes, y su móvil los recoge cada \(FamilyStore.phoneSyncMinutes) minutos y deja su batería y, si se acepta en su móvil, su ubicación.")
                }

                Section("Supabase") {
                    TextField("https://xxxx.supabase.co", text: $url)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.URL)
                    SecureField("Clave pública (anon)", text: $key)
                    Button {
                        busy = true
                        Task {
                            await store.saveCloudCredentials(url: url, key: key)
                            if case .ok = store.cloud { await store.refresh() }
                            busy = false
                        }
                    } label: {
                        HStack {
                            Text("Guardar y comprobar")
                            if busy { Spacer(); ProgressView() }
                        }
                    }
                    .disabled(busy || url.isEmpty || key.isEmpty)
                }

                if store.isCloudConfigured {
                    Section {
                        Button("Desconectar", role: .destructive) {
                            store.disconnectCloud()
                            url = ""
                            key = ""
                        }
                    }
                }

                Section {
                    Button("Volver a los datos de ejemplo", role: .destructive) { confirmReset = true }
                } footer: {
                    Text("Borra de este iPhone los contactos, medicinas, fotos y lugares que hayas añadido en las pruebas.")
                }
            }
            .navigationTitle("Conexión con los móviles")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Hecho") { dismiss() }
                }
            }
            .confirmationDialog("¿Borrar lo añadido en las pruebas?", isPresented: $confirmReset, titleVisibility: .visible) {
                Button("Borrar y volver al ejemplo", role: .destructive) { store.resetToSample() }
            }
            .onAppear {
                url = store.supabaseUrl
                key = store.supabaseKey
            }
        }
    }

    @ViewBuilder private var statusRow: some View {
        switch store.cloud {
        case .notConfigured:
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Sin conectar").font(.headline)
                    Text("Todo lo que hagas se guarda solo en este iPhone.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            } icon: { Image(systemName: "icloud.slash").foregroundStyle(.orange) }
        case .untested:
            Label("Guardada, sin comprobar", systemImage: "icloud")
        case .ok(let at):
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Conectada").font(.headline)
                    Text("Comprobado \(Fmt.relative(at))").font(.footnote).foregroundStyle(.secondary)
                }
            } icon: { Image(systemName: "checkmark.icloud.fill").foregroundStyle(Brand.callGreen) }
        case .failed(let why):
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("No funciona").font(.headline)
                    Text(why).font(.footnote).foregroundStyle(.secondary)
                }
            } icon: { Image(systemName: "exclamationmark.icloud.fill").foregroundStyle(Brand.danger) }
        }
    }
}
