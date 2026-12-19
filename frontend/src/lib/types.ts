/** Shapes of the backend's public and booking APIs (see the controllers under /api/v1). */

export type PageResponse<T> = { content: T[]; page: number; size: number; totalElements: number; totalPages: number }

export type StationSuggestion = { code: string; name: string; state: string | null }

export type TrainOption = {
  trainNumber: string
  trainName: string
  category: string
  routeId: number
  departure: string
  arrival: string
  durationMinutes: number
  distanceKm: number
  trainStartDate: string
  runningDays: string[]
  distanceEstimated: boolean
  runningDaysAssumed: boolean
}

export type SearchResult = {
  from: { code: string; name: string }
  to: { code: string; name: string }
  date: string
  trains: TrainOption[]
  sources: { name: string; url: string | null; license: string | null; notes: string | null }[]
}

export type Quota = 'GENERAL' | 'TATKAL'
export type TravelClass = 'SL' | '3A' | '2A' | '1A' | 'CC' | 'EC'

export type ClassAvailability = {
  travelClass: TravelClass
  status: 'AVAILABLE' | 'RAC' | 'WAITLIST'
  available: number
  racAvailable: number
  capacity: number
  waitlisted: number
}

export type JourneyInfo = {
  runId: number
  trainNumber: string
  trainName: string
  trainStartDate: string
  runStatus: string
  from: { code: string; name: string }
  to: { code: string; name: string }
  departure: string
  arrival: string
  fromSeq: number
  toSeq: number
}

export type Availability = { journey: JourneyInfo; quota: Quota; classes: ClassAvailability[] }

export type CoachAvailability = { position: number; coachCode: string; travelClass: TravelClass; available: number; inQuota: number }
export type CoachStrip = { journey: JourneyInfo; quota: Quota; coaches: CoachAvailability[] }

export type SeatState = 'AVAILABLE' | 'BOOKED' | 'HELD' | 'OTHER_QUOTA' | 'RAC_BERTH'
export type SeatView = {
  seatId: number
  seatNo: number
  berthType: string
  bayNo: number | null
  cabinCode: string | null
  gridRow: number
  gridCol: number
  state: SeatState
  racPlacesFree: number
}
export type SeatMap = {
  journey: JourneyInfo
  quota: Quota
  coachCode: string
  travelClass: TravelClass
  gridRows: number
  gridCols: number
  seats: SeatView[]
}

export type BookingStatus = 'LOCKED' | 'PAYMENT_PENDING' | 'CONFIRMED' | 'PAYMENT_FAILED' | 'EXPIRED' | 'CANCELLED' | 'PARTIALLY_CANCELLED'

export type BookingPassenger = {
  ordinal: number
  name: string
  age: number
  gender: string
  berthPreference: string | null
  bookedStatus: string
  status: string
  coachCode: string | null
  seatNo: number | null
  berthType: string | null
  racNo: number | null
  wlNo: number | null
  waitlistPosition: number | null
  fare: number
}

export type CancelledPassenger = { ordinal: number; statusBefore: string; fare: number; charge: number; refund: number; rule: string }
export type BookingCancellation = {
  ref: string
  at: string
  hoursBeforeDeparture: number
  fare: number
  charge: number
  refund: number
  passengers: CancelledPassenger[]
}

export type Booking = {
  ref: string
  pnr: string | null
  status: BookingStatus
  holdExpiresAt: string | null
  holdActive: boolean
  train: { number: string; name: string }
  from: { code: string; name: string }
  to: { code: string; name: string }
  departure: string
  arrival: string
  journeyDate: string
  travelClass: TravelClass
  quota: Quota
  allocationMode: 'MANUAL' | 'AUTO'
  passengers: BookingPassenger[]
  fareTotal: number
  fare: unknown
  createdAt: string
  confirmedAt: string | null
  cancelledAt: string | null
  history: { from: string | null; to: string; reason: string | null; at: string }[]
  cancellations: BookingCancellation[]
}

export type BookingSummary = {
  ref: string
  pnr: string | null
  status: BookingStatus
  holdActive: boolean
  train: { number: string; name: string }
  from: { code: string; name: string }
  to: { code: string; name: string }
  departure: string
  travelClass: TravelClass
  passengers: number
  fareTotal: number
  createdAt: string
}

export type Payment = {
  paymentRef: string
  bookingRef: string
  status: string
  amount: number
  currency: string
  gatewaySessionId: string | null
  checkoutPath: string | null
  holdExpiresAt: string | null
  createdAt: string
  completedAt: string | null
}
export type Refund = { refundRef: string; reason: string; status: string; amount: number; attempts: number; createdAt: string; processedAt: string | null }
export type PaymentHistory = { bookingRef: string; payments: Payment[]; refunds: Refund[] }

export type Checkout = {
  sessionId: string
  merchantRef: string
  amount: number
  currency: string
  status: 'CREATED' | 'PENDING' | 'SUCCESS' | 'FAILED' | 'TIMED_OUT'
}

export type PnrStatus = {
  pnr: string
  train: { number: string; name: string }
  journeyDate: string
  departure: string
  arrival: string
  from: { code: string; name: string }
  to: { code: string; name: string }
  travelClass: TravelClass
  quota: Quota
  bookingStatus: string
  chartStatus: string
  passengers: { number: number; name: string; bookingStatus: string; currentStatus: string }[]
}

export type AppNotification = {
  id: number
  kind: string
  title: string
  body: string
  bookingRef: string | null
  createdAt: string
  readAt: string | null
}
