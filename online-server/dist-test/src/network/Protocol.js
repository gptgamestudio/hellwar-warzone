"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.AI_DIFFICULTIES = exports.BALANCE_MODES = exports.EMPIRE_TYPES = exports.HELICOPTER_CLASSES = exports.SNAPSHOT_ENCODING_VERSION = exports.PROTOCOL_VERSION = void 0;
exports.createMessageId = createMessageId;
exports.PROTOCOL_VERSION = 1;
exports.SNAPSHOT_ENCODING_VERSION = 2;
exports.HELICOPTER_CLASSES = [
    "SCOUT",
    "HEAVY_GUNSHIP",
    "STEALTH",
    "ULTIMATE_WAR",
];
exports.EMPIRE_TYPES = ["DRAGON", "ALIEN", "ORC", "HUMAN"];
exports.BALANCE_MODES = [
    "STANDARDIZED",
    "POWER_BRACKET",
    "HANGAR_SCALED",
];
exports.AI_DIFFICULTIES = [
    "ROOKIE",
    "TACTICAL",
    "VETERAN",
    "ACE",
];
let messageCounter = 0;
function createMessageId(prefix = "srv") {
    messageCounter = (messageCounter + 1) >>> 0;
    return `${prefix}-${Date.now().toString(36)}-${messageCounter.toString(36)}`;
}
