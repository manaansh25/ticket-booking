import type { RouteObject } from 'react-router'
import { AccountPage } from '../features/auth/AccountPage'
import { GuestOnly, RequireAuth } from '../features/auth/guards'
import { LoginPage } from '../features/auth/LoginPage'
import { RegisterPage } from '../features/auth/RegisterPage'
import { BookingPage } from '../features/booking/BookingPage'
import { BookingsPage } from '../features/booking/BookingsPage'
import { BookPage } from '../features/booking/BookPage'
import { NotificationsPage } from '../features/notifications/NotificationsPage'
import { CheckoutPage } from '../features/payment/CheckoutPage'
import { PnrPage } from '../features/pnr/PnrPage'
import { SearchResultsPage } from '../features/search/SearchResultsPage'
import { HomePage } from '../features/home/HomePage'
import { AppLayout } from './AppLayout'
import { NotFoundPage } from './NotFoundPage'

export const routes: RouteObject[] = [
  {
    element: <AppLayout />,
    children: [
      { index: true, element: <HomePage /> },
      { path: 'trains', element: <SearchResultsPage /> },
      { path: 'pnr', element: <PnrPage /> },
      { path: 'pay/:sessionId', element: <CheckoutPage /> },
      {
        element: <GuestOnly />,
        children: [
          { path: 'login', element: <LoginPage /> },
          { path: 'register', element: <RegisterPage /> },
        ],
      },
      {
        element: <RequireAuth />,
        children: [
          { path: 'account', element: <AccountPage /> },
          { path: 'book', element: <BookPage /> },
          { path: 'bookings', element: <BookingsPage /> },
          { path: 'bookings/:ref', element: <BookingPage /> },
          { path: 'notifications', element: <NotificationsPage /> },
        ],
      },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
