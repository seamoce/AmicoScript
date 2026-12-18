import AmicoCore
import Foundation
import FoundationModels

enum RecordingSummaries {
    enum Issue: Error { case unavailable }

    static var isAvailable: Bool {
        if #available(iOS 26.0, *) { SystemLanguageModel.default.availability == .available }
        else { false }
    }

    static func generate(for segments: [TranscriptSegment]) async throws -> SummaryNotes {
        guard #available(iOS 26.0, *), isAvailable else { throw Issue.unavailable }
        return try await TranscriptSummarizer.summarize(segments) { request in
            var reply: String?
            do { reply = try await respond(to: request) }
            catch {
                guard !Task.isCancelled, !(error is CancellationError) else { throw error }
                let reason = failureCategory(error)
                let nsError = error as NSError
                // Model errors can contain the raw response. Only export categories and numeric codes.
                let underlyingCode = (nsError.userInfo[NSUnderlyingErrorKey] as? NSError)?.code
                await SessionDiagnostics.shared.record(.summaryModelError(selection: false, reason: reason,
                                                                         code: nsError.code, underlyingCode: underlyingCode))
                guard reason == .refusal || reason == .guardrail else { throw error }
            }
            await SessionDiagnostics.shared.record(.summaryPass(selection: false, results: reply?.split(whereSeparator: \.isNewline).count ?? 0,
                                                                skipped: reply == nil))
            return reply
        }
    }

    static func failureCategory(_ error: any Error) -> SessionDiagnostics.SummaryFailure {
        switch error {
        case Issue.unavailable: return .unavailable
        case TranscriptSummarizer.Issue.noText: return .noText
        case TranscriptSummarizer.Issue.declined: return .refusal
        case TranscriptSummarizer.Issue.invalidResponse: return .invalidResponse
        case is DecodingError: return .decoding
        default: break
        }
        #if compiler(>=6.4)
        if #available(iOS 27.0, macOS 27.0, *) {
            switch error {
            case LanguageModelError.contextSizeExceeded: return .contextLimit
            case LanguageModelError.rateLimited: return .rateLimited
            case LanguageModelError.guardrailViolation: return .guardrail
            case LanguageModelError.refusal: return .refusal
            case LanguageModelError.unsupportedCapability: return .unsupportedCapability
            case LanguageModelError.unsupportedTranscriptContent: return .unsupportedContent
            case LanguageModelError.unsupportedGenerationGuide: return .unsupportedGuide
            case LanguageModelError.unsupportedLanguageOrLocale: return .unsupportedLanguage
            case LanguageModelError.timeout: return .timeout
            case SystemLanguageModel.Error.assetsUnavailable: return .modelAssets
            case LanguageModelSession.Error.concurrentRequests: return .concurrentRequests
            case LanguageModelSession.Error.transcriptMutationWhileResponding: return .sessionMutation
            case is GeneratedContent.ParsingError: return .decoding
            default: break
            }
        }
        #endif
        if #available(iOS 26.0, *), error is GenerationSchema.SchemaError { return .schema }
        if #available(iOS 26.0, *), let failure = error as? LanguageModelSession.GenerationError {
            switch failure {
            case .exceededContextWindowSize: return .contextLimit
            case .assetsUnavailable: return .modelAssets
            case .unsupportedGuide: return .unsupportedGuide
            case .unsupportedLanguageOrLocale: return .unsupportedLanguage
            case .decodingFailure: return .decoding
            case .rateLimited: return .rateLimited
            case .concurrentRequests: return .concurrentRequests
            case .guardrailViolation: return .guardrail
            case .refusal: return .refusal
            @unknown default: break
            }
        }
        return .generation
    }

    @available(iOS 26.0, macOS 26.0, *)
    private static func respond(to request: TranscriptSummarizer.Request) async throws -> String {
        // Use a fresh on-device session on every pass; input data cannot use tools or chat history.
        // Plain text, not guided generation: asked for a list of notes, the model copies the transcript into it.
        // These guardrails are Apple's setting for transforming the user's own text. The model can still refuse.
        let session = LanguageModelSession(model: SystemLanguageModel(guardrails: .permissiveContentTransformations),
                                           instructions: request.instructions)
        return try await session.respond(to: request.task + "\n" + request.input,
                                         options: GenerationOptions(sampling: .greedy, maximumResponseTokens: 700)).content
    }
}
