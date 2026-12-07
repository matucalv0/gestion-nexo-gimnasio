// All values are fictional, including derived states and formatted amounts.
export type Member = {
  dni: string; name: string; email: string; phone: string; plan: string;
  status: "Vigente" | "Por vencer" | "Vencida" | "Sin cobertura";
  expiry: string; lastVisit: string; initials: string;
}
export const members: Member[] = [
  { dni: "90000001", name: "Lucía Torres", email: "lucia@example.invalid", phone: "11 5555-0101", plan: "Pase libre", status: "Vigente", expiry: "28 dic 2026", lastVisit: "Hoy, 09:24", initials: "LT" },
  { dni: "90000002", name: "Mateo Fernández", email: "mateo@example.invalid", phone: "11 5555-0102", plan: "3 veces por semana", status: "Por vencer", expiry: "10 dic 2026", lastVisit: "Hoy, 08:45", initials: "MF" },
  { dni: "90000003", name: "Valentina Ruiz", email: "valentina@example.invalid", phone: "11 5555-0103", plan: "Pase libre", status: "Vigente", expiry: "03 ene 2027", lastVisit: "Ayer, 19:10", initials: "VR" },
  { dni: "90000004", name: "Tomás Herrera", email: "tomas@example.invalid", phone: "11 5555-0104", plan: "2 veces por semana", status: "Vencida", expiry: "30 nov 2026", lastVisit: "28 nov 2026", initials: "TH" },
  { dni: "90000005", name: "Sofía Molina", email: "sofia@example.invalid", phone: "11 5555-0105", plan: "Pase libre", status: "Vigente", expiry: "19 dic 2026", lastVisit: "Ayer, 17:30", initials: "SM" },
  { dni: "90000006", name: "Benjamín Castro", email: "benjamin@example.invalid", phone: "11 5555-0106", plan: "—", status: "Sin cobertura", expiry: "—", lastVisit: "15 nov 2026", initials: "BC" },
  { dni: "90000007", name: "Camila Vega", email: "camila@example.invalid", phone: "11 5555-0107", plan: "3 veces por semana", status: "Vigente", expiry: "22 dic 2026", lastVisit: "05 dic 2026", initials: "CV" },
  { dni: "90000008", name: "Joaquín Rojas", email: "joaquin@example.invalid", phone: "11 5555-0108", plan: "Pase libre", status: "Por vencer", expiry: "09 dic 2026", lastVisit: "04 dic 2026", initials: "JR" },
]
