package com.ziyaulhuk.alexa.api

import org.json.JSONArray
import org.json.JSONObject

/**
 * GraphQL documents copied from current Alexa clients (alexapy 1.40.0 /
 * alexa_media_player 5.24.x). These are undocumented and may change.
 */
object GraphQl {

    val SMARTHOME_QUERY = """
        query CustomerSmartHome {
            endpoints(
              endpointsQueryParams: { paginationParams: { disablePagination: true } }
            ) {
                items {
                    id
                    friendlyName
                    model {
                        type
                        value {
                            text
                            locale
                        }
                    }
                    dmsIdentifier {
                        deviceType
                        dsn
                    }
                    legacyAppliance {
                        applianceId
                        applianceTypes
                        friendlyName
                        friendlyDescription
                        manufacturerName
                        connectedVia
                        modelName
                        entityId
                        aliases
                        capabilities
                        customerDefinedDeviceType
                        alexaDeviceIdentifierList
                        driverIdentity
                        additionalApplianceDetails
                    }
                }
            }
        }
    """.trimIndent()

    val SMARTHOME_QUERY_LEGACY = """
        query CustomerSmartHome {
            endpoints(
              endpointsQueryParams: { paginationParams: { disablePagination: true } }
            ) {
                items {
                    legacyAppliance {
                        applianceId
                        applianceTypes
                        friendlyName
                        friendlyDescription
                        manufacturerName
                        connectedVia
                        modelName
                        entityId
                        aliases
                        capabilities
                        customerDefinedDeviceType
                        alexaDeviceIdentifierList
                        driverIdentity
                    }
                }
            }
        }
    """.trimIndent()

    val GET_ENDPOINT_FEATURES = """
        query getEndpointFeatures(${'$'}endpointIds: [String]!) {
          listEndpoints(listEndpointsInput: {
            latencyTolerance: LOW, endpointIds: ${'$'}endpointIds, includeHouseholdDevices: true
          }) {
            endpoints {
              endpointId: id
              features {
                name
                instance
                properties {
                  __typename
                  ... on TemperatureSensor {
                    value { value scale }
                    timeOfSample
                    timeOfLastChange
                  }
                  ... on RangeValue { rangeValue { value } timeOfSample timeOfLastChange }
                  ... on DetectionState { detectionStateValue timeOfSample timeOfLastChange }
                  ... on Power { powerStateValue timeOfSample timeOfLastChange }
                  ... on Brightness { brightnessStateValue timeOfSample timeOfLastChange }
                  ... on ToggleState { toggleStateValue timeOfSample timeOfLastChange }
                  ... on ColorTemperature {
                    colorTemperatureInKelvinStateValue
                    timeOfSample
                    timeOfLastChange
                  }
                  ... on Color {
                    colorStateValue { hue saturation brightness }
                    timeOfSample
                    timeOfLastChange
                  }
                }
              }
            }
          }
        }
    """.trimIndent()

    val SET_ENDPOINT_FEATURES = """
        mutation setEndpointFeatures(${'$'}setEndpointFeaturesInput: SetEndpointFeaturesInput!) {
          setEndpointFeatures(setEndpointFeaturesInput: ${'$'}setEndpointFeaturesInput) {
            featureControlResponses {
              endpointId featureName instance featureOperationName code
            }
            errors { code message }
          }
        }
    """.trimIndent()

    /**
     * Require exactly one matching SUCCESS response per singleton operation.
     * An HTTP 200 alone is not proof of success.
     */
    fun evaluateCommandAck(
        root: JSONObject,
        requests: List<FeatureCommand>,
    ): AckEvaluation {
        val topErrors = root.optJSONArray("errors")
        if (topErrors != null && topErrors.length() > 0) {
            return AckEvaluation(false, null, topErrors.toString(), "GraphQL errors")
        }

        val data = root.optJSONObject("data")?.optJSONObject("setEndpointFeatures")
            ?: return AckEvaluation(false, null, null, "Missing setEndpointFeatures data")

        val innerErrors = data.optJSONArray("errors")
        if (innerErrors != null && innerErrors.length() > 0) {
            return AckEvaluation(false, data.optJSONArray("featureControlResponses"), innerErrors.toString(), "Mutation errors")
        }

        val responses = data.optJSONArray("featureControlResponses")
            ?: return AckEvaluation(false, null, null, "Missing featureControlResponses")

        if (responses.length() != requests.size) {
            return AckEvaluation(
                false,
                responses,
                null,
                "Expected ${requests.size} responses, got ${responses.length()}",
            )
        }

        for (request in requests) {
            var matches = 0
            for (i in 0 until responses.length()) {
                val reply = responses.optJSONObject(i) ?: continue
                if (reply.optString("code") == "SUCCESS" &&
                    reply.optString("endpointId") == request.endpointId &&
                    reply.optString("featureName") == request.featureName &&
                    reply.optString("featureOperationName") == request.operation
                ) {
                    matches++
                }
            }
            if (matches != 1) {
                return AckEvaluation(
                    false,
                    responses,
                    null,
                    "Operation ${request.featureName}/${request.operation} matched $matches responses",
                )
            }
        }

        return AckEvaluation(true, responses, null, null)
    }
}

data class AckEvaluation(
    val accepted: Boolean,
    val responses: JSONArray?,
    val errors: String?,
    val reason: String?,
)
