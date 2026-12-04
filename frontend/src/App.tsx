import { Navigate, Route, Routes } from 'react-router-dom'
import { AuthProvider } from './auth/AuthContext'
import { ProtectedRoute } from './auth/ProtectedRoute'
import { DashboardLayout } from './layouts/DashboardLayout'
import { LoginPage } from './pages/LoginPage'
import { OverviewPage } from './pages/OverviewPage'
import { FraudAnalysisPage } from './pages/FraudAnalysisPage'
import { SignatureAnalysisPage } from './pages/SignatureAnalysisPage'
import { FundsAvailabilityPage } from './pages/FundsAvailabilityPage'
import { ManualReviewPage } from './pages/ManualReviewPage'
import { UploadPage } from './pages/UploadPage'
import { ChequeProcessingPage } from './pages/ChequeProcessingPage'
import { ChequeDetailPage } from './pages/ChequeDetailPage'
import { ReportsPage } from './pages/ReportsPage'
import { AuditLogsPage } from './pages/AuditLogsPage'
import { UsersPage } from './pages/UsersPage'
import { SettingsPage } from './pages/SettingsPage'
import { ROUTE_ROLES } from './lib/permissions'

export function App() {
  return (
    <AuthProvider>
      <Routes>
        <Route path="/login" element={<LoginPage />} />

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.overview} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/" element={<OverviewPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.cheques} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/cheques" element={<ChequeProcessingPage />} />
            <Route path="/cheques/:id" element={<ChequeDetailPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.upload} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/upload" element={<UploadPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.fraud} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/fraud-analysis" element={<FraudAnalysisPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.funds} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/funds-availability" element={<FundsAvailabilityPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.signature} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/signature-analysis" element={<SignatureAnalysisPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.manualReview} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/manual-review" element={<ManualReviewPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.reports} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/reports" element={<ReportsPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.auditLogs} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/audit-logs" element={<AuditLogsPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.users} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/users" element={<UsersPage />} />
          </Route>
        </Route>

        <Route element={<ProtectedRoute allowedRoles={ROUTE_ROLES.settings} />}>
          <Route element={<DashboardLayout />}>
            <Route path="/settings" element={<SettingsPage />} />
          </Route>
        </Route>

        <Route path="*" element={<Navigate to="/" replace />} />
      </Routes>
    </AuthProvider>
  )
}
