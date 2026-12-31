import IdentityLookup
import RuleCore

final class MessageFilterExtension: ILMessageFilterExtension, ILMessageFilterQueryHandling {
    func handle(_ queryRequest: ILMessageFilterQueryRequest,
                context: ILMessageFilterExtensionContext,
                completion: @escaping (ILMessageFilterQueryResponse) -> Void) {
        let response = ILMessageFilterQueryResponse()
        let snapshot = try? RuleStore.shared().read()
        response.action = snapshot?.filters(sender: queryRequest.sender) == true ? .junk : .none
        // Never access queryRequest.messageBody, persist a message, or defer to a server.
        completion(response)
    }
}
