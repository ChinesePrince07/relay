import { registerDevice } from '../../lib/devices.js';
import { devicesDeps, handler } from '../../lib/http.js';

export const POST = handler((deps, input, request) => {
  return registerDevice(deps, request.headers.get('authorization'), input);
}, devicesDeps);
