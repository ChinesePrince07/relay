import { removeDevice } from '../../lib/devices.js';
import { devicesDeps, handler } from '../../lib/http.js';

export const POST = handler((deps, input, request) => {
  return removeDevice(deps, request.headers.get('authorization'), input);
}, devicesDeps);
